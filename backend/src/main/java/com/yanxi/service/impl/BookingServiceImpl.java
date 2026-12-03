package com.yanxi.service.impl;

import com.yanxi.dto.BookingVO;
import com.yanxi.dto.Result;
import com.yanxi.entity.Space;
import com.yanxi.entity.Slot;
import com.yanxi.entity.Booking;
import com.yanxi.entity.SlotDetail;
import com.yanxi.mapper.BookingMapper;
import com.yanxi.service.ISlotDetailService;
import com.yanxi.service.ISpaceService;
import com.yanxi.service.IBookingService;
import com.yanxi.service.ISlotService;
import com.yanxi.utils.RedisConstants;
import com.yanxi.utils.RedisIdWorker;
import com.yanxi.utils.UserHolder;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.context.ApplicationContext;
import org.springframework.context.event.ContextRefreshedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.connection.stream.Consumer;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.connection.stream.StreamReadOptions;
import org.springframework.data.redis.connection.stream.PendingMessage;
import org.springframework.data.redis.connection.stream.PendingMessages;
import org.springframework.data.redis.connection.stream.RecordId;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Range;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.serializer.RedisSerializer;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.annotation.PostConstruct;
import javax.annotation.PreDestroy;
import javax.annotation.Resource;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 座位抢座服务实现。
 * <p>
 * 完整演进路径（面试可直接照讲）：
 * <ol>
 *   <li>基础版：查活动 → 判断库存 → 扣 MySQL → 建单（同步，直接打 DB）</li>
 *   <li>乐观锁超卖：扣库存用 {@code UPDATE ... SET stock=stock-1 WHERE stock>0}（CAS），库存不会变负</li>
 *   <li>一人一单：JVM {@code synchronized(userId.intern())} 防同用户并发 → 集群下失效，引出分布式锁</li>
 *   <li>分布式锁：SET NX EX + Lua 原子释放 → 升级为 Redisson 可重入锁（看门狗续期）</li>
 *   <li>终极优化（{@link #grabSlot}）：<b>Lua 原子预校验「库存+一人一单」+ Redis Stream 异步落库</b></li>
 *   <li>兜底：DB 唯一索引 {@code uk_user_slot(user_id, slot_id)} 做最后一道防线</li>
 * </ol>
 * 最终对外暴露的是第 5 步方案：它把「判断 + 扣库存」压缩成一个 Redis 单线程原子操作（Lua），
 * 不再需要分布式锁（锁的本质也是把并发串行化，Lua 用更低的成本达到同样的效果），
 * 并把建单/扣 DB 库存这段耗时操作异步化。Redisson 锁版（{@link #grabSlotWithLock}）
 * 作为演进对照保留，分布式锁场景一律用 Redisson。
 *
 * @author 李石
 */
@Slf4j
@Service
public class BookingServiceImpl extends ServiceImpl<BookingMapper, Booking> implements IBookingService {

    @Resource
    private ISlotDetailService grabSlotService;

    /** 预约列表与核销需要关联出时段、空间信息 */
    @Resource
    private ISlotService slotService;

    @Resource
    private ISpaceService spaceService;

    @Resource
    private RedisIdWorker redisIdWorker;

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    @Resource
    private RedissonClient redissonClient;

    @Resource
    private ApplicationContext applicationContext;

    /** 订单超时关单：落库成功后发延迟消息到 RabbitMQ（TTL 到期 → 死信队列 → 关单+回滚） */
    @Resource
    private OrderDelayPublisher orderDelayPublisher;

    /**
     * 自身的 AOP 代理对象，供后台消费线程调用 {@link #createBooking} 时使用。
     * <p>这里没有用 {@code AopContext.currentProxy()}，因为它依赖 ThreadLocal，
     * <b>只有在「代理方法的调用链内部」才有值</b>。后台消费线程是裸线程直接执行 run 方法，
     * 不在任何代理调用链中，此时调用 currentProxy() 会抛
     * {@code IllegalStateException: Cannot find current proxy}。
     * 因此在初始化阶段直接从容器取出代理对象，保证后台线程也能走代理 → {@code @Transactional} 生效。
     */
    private IBookingService selfProxy;

    /** 消费线程是否已在容器就绪后启动（ContextRefreshedEvent 可能重复触发，用它保证只启动一次） */
    private final AtomicBoolean consumerStarted = new AtomicBoolean(false);

    /**
     * 线程池：专用于后台异步消费抢座订单，避免阻塞 Tomcat 业务线程。单线程保证同一消息顺序处理。
     */
    private static final ExecutorService GRAB_ORDER_EXECUTOR = Executors.newSingleThreadExecutor(
            r -> {
                Thread t = new Thread(r);
                t.setName("grab-order-consumer");
                t.setDaemon(true);
                return t;
            });

    /** 消费线程运行标志：应用关闭时置 false，配合 shutdownNow 让后台线程优雅退出，避免 Redis 连接已销毁后还继续 read 刷报错 */
    private volatile boolean running = true;

    /**
     * 优雅关闭钩子：容器销毁 bean 时触发。
     * 置 running=false 让死循环退出；shutdownNow() 向消费线程发中断，
     * 使其从阻塞的 Redis Stream read（block 2s）中唤醒后退出，不再访问已关闭的 Redis 连接。
     */
    @PreDestroy
    public void destroy() {
        running = false;
        GRAB_ORDER_EXECUTOR.shutdownNow();
    }

    /**
     * 抢座预校验 Lua 脚本（原子执行，杜绝「判断与扣减」之间的竞态）。
     * <pre>
     *   KEYS[1] = 库存 key      slot:stock:{slotId}
     *   KEYS[2] = 一人一单 key   slot:order:{slotId}（Set，元素 = userId）
     *   ARGV[1] = userId
     *   返回值：0 = 放行（已扣库存 + 记录一人一单）；1 = 库存不足；2 = 重复下单
     * </pre>
     */
    private static final DefaultRedisScript<Long> GRAB_SCRIPT;

    static {
        GRAB_SCRIPT = new DefaultRedisScript<>();
        GRAB_SCRIPT.setLocation(new ClassPathResource("grab.lua"));
        GRAB_SCRIPT.setResultType(Long.class);
    }

    /**
     * 启动钩子：创建 Stream 消费组（幂等）→ 取自身代理 → 启动后台消费线程。
     * <p>此处不预热库存：抢座时段的库存在「新增抢座时段」时写入 Redis
     * （见 {@code SlotServiceImpl#addSlotDetail}），新增即生效，无需启动扫描。
     */
    @PostConstruct
    private void init() {
        // 1. 创建 Stream 消费组；stream 不存在时用 MKSTREAM 一并创建，已存在则忽略 BUSYGROUP
        try {
            byte[] key = RedisSerializer.string().serialize(RedisConstants.STREAM_ORDERS_KEY);
            stringRedisTemplate.getConnectionFactory().getConnection()
                    .xGroupCreate(key, "g1", ReadOffset.from("0"), true);
        } catch (Exception ignore) {
            // BUSYGROUP: Consumer Group name already exists —— 视为成功
        }
        // 2（取自身代理）与 3（启动消费线程）改到容器就绪后执行，见 onContextReady()
    }

    /**
     * 容器刷新完成后：取出自身 AOP 代理，再启动后台消费线程。
     * <p>为什么不放在 {@code @PostConstruct} 里：<b>Spring Boot 2.6 起默认禁止循环引用</b>，
     * 而 {@code @PostConstruct} 阶段当前 bean 仍处于 "currently in creation" 状态，
     * 此时对自己 {@code getBean()} 会抛 {@code BeanCurrentlyInCreationException}
     * （Boot 2.5 及以前默认允许，所以旧代码能正常启动）。
     * 推迟到 {@link ContextRefreshedEvent}（容器已刷新完毕）后再取，bean 已完全就绪，
     * 拿到的就是带事务增强的代理对象。
     */
    @EventListener(ContextRefreshedEvent.class)
    public void onContextReady() {
        if (!consumerStarted.compareAndSet(false, true)) {
            return; // 已启动过，忽略重复事件
        }
        selfProxy = applicationContext.getBean(IBookingService.class);
        GRAB_ORDER_EXECUTOR.submit(this::handlePendingOrders);
    }

    // ============================ 最终方案：Lua 预校验 + Stream 异步 ============================

    /**
     * 抢座下单（对外暴露的最终方案）。
     * <p>流程：Lua 原子预校验 → 通过则生成订单ID并投递 Stream → 立即返回订单ID（预下单成功）；
     * 真正的建单与扣 DB 库存由后台线程异步完成。
     */
    @Override
    public Result grabSlot(Long slotId) {
        // 活动时段校验（业务闭环）：tb_slot_detail 里配置了生效/失效时间，
        // 但原实现只跑 Lua 预扣，未开始或已结束的时段同样能被抢购，属于业务规则漏检。
        // 这里在入口用权威数据源按主键查一次（成本 <1ms），不通过则直接拒绝，
        // 避免后续 Lua 扣库存、Stream 投递等一系列不可逆动作。
        SlotDetail grabSlot = grabSlotService.getById(slotId);
        if (grabSlot == null) {
            return Result.fail("抢座活动不存在");
        }
        LocalDateTime now = LocalDateTime.now();
        if (now.isBefore(grabSlot.getBeginTime())) {
            return Result.fail("抢座活动尚未开始");
        }
        if (now.isAfter(grabSlot.getEndTime())) {
            return Result.fail("抢座活动已结束");
        }

        Long userId = UserHolder.getUser().getId();

        // 1. Lua 原子预校验：库存充足 && 未重复下单（同时完成 Redis 库存扣减 + 一人一单记录）
        Long result = stringRedisTemplate.execute(
                GRAB_SCRIPT,
                Arrays.asList(
                        RedisConstants.SLOT_STOCK_KEY + slotId,
                        RedisConstants.SLOT_ORDER_KEY + slotId),
                userId.toString());

        int r = (result == null) ? -1 : result.intValue();
        if (r == 1) {
            return Result.fail("库存不足");
        }
        if (r == 2) {
            return Result.fail("不能重复下单");
        }
        if (r != 0) {
            return Result.fail("抢座失败，请稍后再试");
        }

        // 2. 预校验通过 → 提前生成全局唯一订单ID（IdType.INPUT，必须由程序生成）
        long orderId = redisIdWorker.nextId("order");

        // 3. 投递消息到 Stream，等待异步落库（把几百毫秒的 DB 操作从请求链路剥离）
        Map<String, String> message = new HashMap<>(4);
        message.put("id", String.valueOf(orderId));
        message.put("userId", userId.toString());
        message.put("slotId", slotId.toString());
        stringRedisTemplate.opsForStream().add(RedisConstants.STREAM_ORDERS_KEY, message);

        // 4. 立即返回订单ID（异步落库，前端凭此ID查询/支付，避免用户排队等待 DB）
        return Result.ok(orderId);
    }

    /**
     * 后台消费线程：从 Stream 读取消息 → 事务落库（建单 + 扣 DB 库存）→ ACK。
     * 消费失败（异常）不 ACK，消息进入 pending 列表，等待后续重试，保证不丢单。
     */
    private void handlePendingOrders() {
        while (running) {
            // 0. 先消化 PEL 里「已读未 ACK」的超时消息（处理中崩溃/落库失败残留），做真正的重试
            claimPending();
            try {
                List<MapRecord<String, Object, Object>> records = stringRedisTemplate.opsForStream().read(
                        Consumer.from("g1", "c1"),
                        StreamReadOptions.empty().count(1).block(Duration.ofSeconds(2)),
                        StreamOffset.create(
                                RedisConstants.STREAM_ORDERS_KEY,
                                ReadOffset.lastConsumed()));
                if (records == null || records.isEmpty()) {
                    continue;
                }
                for (MapRecord<String, Object, Object> record : records) {
                    Map<Object, Object> value = record.getValue();
                    Booking order = new Booking();
                    order.setId(Long.parseLong(String.valueOf(value.get("id"))));
                    order.setUserId(Long.parseLong(String.valueOf(value.get("userId"))));
                    order.setSlotId(Long.parseLong(String.valueOf(value.get("slotId"))));
                    // 必须走 AOP 代理调用，否则同类内直接调用 @Transactional 不生效
                    try {
                        selfProxy.createBooking(order);
                        // 5. 落库成功才 ACK，否则留在 pending 重试
                        stringRedisTemplate.opsForStream().acknowledge(
                                RedisConstants.STREAM_ORDERS_KEY, "g1", record.getId());
                        // 6. 落库确认后发延迟消息：TTL 到期未核销则走死信队列关单+回滚。
                        //    放在 ACK 之后、且用 try 包住，MQ 故障不影响已完成的落库主流程。
                        try {
                            orderDelayPublisher.publish(order.getId());
                        } catch (Exception mqEx) {
                            log.error("订单延迟消息发送失败（不影响已落库订单）：orderId={}", order.getId(), mqEx);
                        }
                    } catch (DuplicateKeyException dke) {
                        // DB 唯一索引 uk_user_slot 冲突：说明该用户此时段已有订单。
                        // createBooking 抛异常已触发事务回滚（库存不会白扣），这里把消息 ACK 掉，
                        // 避免它永远卡在 PEL（主循环用 `>` 读不会自动重投冲突消息）。
                        log.warn("抢座订单唯一索引冲突，按幂等处理并ACK: orderId={}", order.getId());
                        stringRedisTemplate.opsForStream().acknowledge(
                                RedisConstants.STREAM_ORDERS_KEY, "g1", record.getId());
                    }
                }
            } catch (Exception e) {
                if (!running) {
                    // 应用关闭过程中 Redis 连接已被销毁导致的异常，属正常关停，安静退出
                    break;
                }
                // 必须打印，否则消费失败会被静默吞掉极难排查（消息不 ACK 会一直卡在 pending）
                log.error("处理抢座订单异常", e);
                // 消费异常：不 ACK，交由 pending 列表后续重试；短暂休眠防止空转狂打日志
                try {
                    Thread.sleep(50);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }

    /**
     * PEL 巡检：把「已读但未 ACK」的超时消息真正捞回来重试。
     * <p>主循环消费用的是 {@code ReadOffset.lastConsumed()}（即 {@code >}），
     * 它<b>不会自动重投</b>已读未 ACK 的消息，只能靠这里主动 {@code XCLAIM}。
     * 典型来源：消费线程在「落库成功」与「ACK」之间崩溃，或落库抛异常未 ACK。
     * <p>只 claim 空闲超过 10s 的消息（处理中崩溃残留），刚读未 ACK 的不抢，避免重复处理；
     * 同一消息投递次数超过上限（默认 5）视为死信，直接 ACK 丢弃并告警，防止无限重投。
     */
    private void claimPending() {
        PendingMessages pending;
        try {
            pending = stringRedisTemplate.opsForStream()
                    .pending(RedisConstants.STREAM_ORDERS_KEY, "g1", Range.open("-", "+"), 100);
        } catch (Exception e) {
            return; // 拿不到 PEL 信息则跳过，下个循环再试
        }
        if (pending == null) {
            return;
        }
        for (PendingMessage pm : pending) {
            if (pm.getTotalDeliveryCount() > 5) {
                // 超过最大重试：转死信，ACK 丢弃并告警，避免无限重投
                log.error("抢座订单超过最大重试次数，转死信丢弃: msgId={}, totalDeliveryCount={}",
                        pm.getId().getValue(), pm.getTotalDeliveryCount());
                try {
                    stringRedisTemplate.opsForStream().acknowledge(
                            RedisConstants.STREAM_ORDERS_KEY, "g1", pm.getId());
                } catch (Exception ignore) {
                    // 丢弃失败也不阻塞主流程
                }
                continue;
            }
            List<MapRecord<String, Object, Object>> claimed;
            try {
                claimed = stringRedisTemplate.opsForStream().claim(
                        RedisConstants.STREAM_ORDERS_KEY, "g1", "c1",
                        Duration.ofSeconds(10), new RecordId[]{pm.getId()});
            } catch (Exception e) {
                continue; // 本条 claim 失败，跳过，下轮再试
            }
            if (claimed == null) {
                continue;
            }
            for (MapRecord<String, Object, Object> rec : claimed) {
                Map<Object, Object> value = rec.getValue();
                Booking order = new Booking();
                order.setId(Long.parseLong(String.valueOf(value.get("id"))));
                order.setUserId(Long.parseLong(String.valueOf(value.get("userId"))));
                order.setSlotId(Long.parseLong(String.valueOf(value.get("slotId"))));
                try {
                    selfProxy.createBooking(order);
                    stringRedisTemplate.opsForStream().acknowledge(
                            RedisConstants.STREAM_ORDERS_KEY, "g1", rec.getId());
                } catch (DuplicateKeyException dke) {
                    // 唯一索引冲突：视为幂等成功，ACK 掉避免永久卡 PEL
                    log.warn("巡检: 订单唯一索引冲突，幂等ACK: orderId={}", order.getId());
                    stringRedisTemplate.opsForStream().acknowledge(
                            RedisConstants.STREAM_ORDERS_KEY, "g1", rec.getId());
                }
            }
        }
    }

    /**
     * 事务落库：DB 层「一人一单」前置检查 + 乐观锁扣库存（CAS）+ 插入订单。
     * <p>方法上加 {@code @Transactional}，且调用方必须通过 AOP 代理调用
     * （同类内直接调用会绕过代理导致事务失效）。本项目由后台线程通过 {@link #selfProxy} 调用。
     */
    @Override
    @Transactional
    public void createBooking(Booking order) {
        // 1. DB 层一人一单兜底（Redis 已拦截绝大部分，这里是双保险 + 异常补偿）
        Long count = query().eq("user_id", order.getUserId())
                .eq("slot_id", order.getSlotId())
                .count();
        if (count != null && count > 0) {
            return; // 已存在订单，丢弃本次消息（幂等），不扣库存
        }
        // 2. 乐观锁 CAS 扣 DB 库存：stock>0 才允许减，杜绝超卖
        boolean success = grabSlotService.update()
                .setSql("stock = stock - 1")
                .eq("slot_id", order.getSlotId())
                .gt("stock", 0)
                .update();
        if (!success) {
            throw new RuntimeException("库存不足"); // 抛异常触发事务回滚，消息不 ACK 留待重试
        }
        // 3. 插入订单（语义对齐付费自习室「预占」模式）
        //    抢座成功 → status=1（待支付），生成核销码；10 分钟内支付才转 2（已支付待核销），
        //    超时未支付由 RabbitMQ 延迟消息关单（1→4 并回滚库存）。
        //    对齐常州付费自习室案例：下单先锁座+限时支付，避免爽约占座不放。
        order.setStatus(1);
        order.setVerifyCode(genVerifyCode(order.getId()));
        // payTime 不在这里设：只有真正支付（伪支付接口）时才写支付时间
        save(order);
    }

    // ============================ 演进对照：Redisson 可重入锁版（同步） ============================
    // 「分布式锁阶段」的标准写法：用 Redisson 替代 synchronized，解决集群下一人一单。
    // 最终方案（grabSlot）已用 Lua 原子操作取代它，但保留以便理解演进。

    /**
     * 分布式锁版抢座（同步，演进对照用，非主流程）。
     * 要点：RLock 可重入、自动看门狗续期；unlock 前必须校验持有者，避免误释放。
     */
    public Result grabSlotWithLock(Long slotId) {
        Long userId = UserHolder.getUser().getId();
        RLock lock = redissonClient.getLock("lock:grab:" + slotId);
        boolean isLock = lock.tryLock();
        if (!isLock) {
            return Result.fail("不允许重复下单");
        }
        try {
            Long count = query().eq("user_id", userId).eq("slot_id", slotId).count();
            if (count != null && count > 0) {
                return Result.fail("不能重复下单");
            }
            boolean success = grabSlotService.update()
                    .setSql("stock = stock - 1")
                    .eq("slot_id", slotId)
                    .gt("stock", 0)
                    .update();
            if (!success) {
                return Result.fail("库存不足");
            }
            long orderId = redisIdWorker.nextId("order");
            Booking order = new Booking();
            order.setId(orderId);
            order.setUserId(userId);
            order.setSlotId(slotId);
            save(order);
            return Result.ok(orderId);
        } finally {
            if (lock.isHeldByCurrentThread()) {
                lock.unlock();
            }
        }
    }

    // ============================ 研席：我的预约 + 到店核销 ============================

    /**
     * 我的预约列表：按当前登录用户查订单，并批量关联出「时段 + 学习空间」信息。
     * <p>关联字段一律批量查询后用 Map 回填，避免逐条查库造成 N+1。
     */
    @Override
    public Result listMyBookings() {
        Long userId = UserHolder.getUser().getId();
        List<Booking> orders = lambdaQuery()
                .eq(Booking::getUserId, userId)
                .orderByDesc(Booking::getCreateTime)
                .list();
        if (orders == null || orders.isEmpty()) {
            return Result.ok(Collections.emptyList());
        }
        // 1. 收集时段 id，批量查时段
        List<Long> slotIds = new ArrayList<>(orders.size());
        for (Booking o : orders) {
            slotIds.add(o.getSlotId());
        }
        Map<Long, Slot> slotMap = new HashMap<>(slotIds.size());
        List<Long> spaceIds = new ArrayList<>(slotIds.size());
        List<Slot> slots = slotService.listByIds(slotIds);
        if (slots != null) {
            for (Slot v : slots) {
                slotMap.put(v.getId(), v);
                if (v.getSpaceId() != null) {
                    spaceIds.add(v.getSpaceId());
                }
            }
        }
        // 2. 批量查学习空间
        Map<Long, Space> spaceMap = new HashMap<>(spaceIds.size());
        if (!spaceIds.isEmpty()) {
            List<Space> spaces = spaceService.listByIds(spaceIds);
            if (spaces != null) {
                for (Space s : spaces) {
                    spaceMap.put(s.getId(), s);
                }
            }
        }
        // 3. 组装 VO
        List<BookingVO> vos = new ArrayList<>(orders.size());
        for (Booking o : orders) {
            BookingVO vo = new BookingVO();
            vo.setId(o.getId());
            vo.setUserId(o.getUserId());
            vo.setSlotId(o.getSlotId());
            vo.setStatus(o.getStatus());
            vo.setVerifyCode(o.getVerifyCode());
            vo.setCreateTime(o.getCreateTime());
            vo.setPayTime(o.getPayTime());
            vo.setUseTime(o.getUseTime());
            Slot v = slotMap.get(o.getSlotId());
            if (v != null) {
                vo.setSlotTitle(v.getTitle());
                vo.setSlotSubTitle(v.getSubTitle());
                vo.setPayValue(v.getPayValue());
                vo.setSpaceId(v.getSpaceId());
                Space s = spaceMap.get(v.getSpaceId());
                if (s != null) {
                    vo.setSpaceName(s.getName());
                    String imgs = s.getImages();
                    // 空串时返回 null 而不是 ""：前者前端会走默认图，后者会拿到空 src
                    vo.setSpaceImage(imgs == null || imgs.isEmpty() ? null : imgs.split(",")[0]);
                }
            }
            vos.add(vo);
        }
        return Result.ok(vos);
    }

    /**
     * 到店核销：按核销码查订单，用「状态 CAS」把 2（已预约）改成 3（已核销）。
     * <p>CAS 的意义：并发扫码时只有一个请求能命中 {@code status=2} 的更新条件，
     * 杜绝重复核销，不需要额外加锁。
     */
    @Override
    public Result verify(String verifyCode) {
        if (verifyCode == null || verifyCode.trim().isEmpty()) {
            return Result.fail("核销码不能为空");
        }
        Booking order = lambdaQuery()
                .eq(Booking::getVerifyCode, verifyCode.trim())
                .one();
        if (order == null) {
            return Result.fail("核销码无效");
        }
        if (order.getStatus() != null && order.getStatus() == 3) {
            return Result.fail("该预约已核销，请勿重复操作");
        }
        if (order.getStatus() == null || order.getStatus() != 2) {
            return Result.fail("该预约当前状态不可核销");
        }
        boolean ok = lambdaUpdate()
                .eq(Booking::getId, order.getId())
                .eq(Booking::getStatus, 2)
                .set(Booking::getStatus, 3)
                .set(Booking::getUseTime, LocalDateTime.now())
                .update();
        if (!ok) {
            return Result.fail("核销失败，请重试");
        }
        return Result.ok("核销成功");
    }

    /**
     * 伪支付（演示用，不接真实支付网关）：把订单从「待支付(1)」CAS 到「已支付待核销(2)」。
     *
     * <p>三个关键点：
     * <ol>
     *   <li>归属校验：只能支付当前登录用户自己的订单，防止越权。</li>
     *   <li>状态 CAS：{@code WHERE id=? AND status=1 AND user_id=?}——与超时关单(1→4)竞态时，
     *       两个操作抢同一个 status=1，谁先执行谁赢，绝不会出现「支付了又被关单」。</li>
     *   <li>幂等：重复支付时状态已是 2，CAS 未命中，按已支付处理（不报错）。</li>
     * </ol>
     * 支付成功后不撤销 RabbitMQ 里的延迟消息（MQ 不支持撤消息），消息到期进死信队列后
     * 由消费者查到 status=2 自动跳过——靠状态机兜底，这是 at-least-once 消息的正常玩法。
     */
    @Override
    public Result pay(Long orderId) {
        Long userId = UserHolder.getUser().getId();
        Booking order = getById(orderId);
        if (order == null) {
            return Result.fail("订单不存在");
        }
        if (!userId.equals(order.getUserId())) {
            return Result.fail("无权支付该订单");
        }
        // 已支付/已核销：幂等成功
        if (order.getStatus() != null && order.getStatus() >= 2 && order.getStatus() != 4) {
            return Result.ok("订单已支付");
        }
        if (order.getStatus() == null || order.getStatus() != 1) {
            return Result.fail("该订单当前状态不可支付（可能已超时取消）");
        }
        // 状态 CAS：1（待支付）→ 2（已支付待核销），同时写支付时间
        boolean ok = lambdaUpdate()
                .eq(Booking::getId, orderId)
                .eq(Booking::getStatus, 1)
                .set(Booking::getStatus, 2)
                .set(Booking::getPayTime, LocalDateTime.now())
                .update();
        if (!ok) {
            // 并发下与超时关单竞态，关单先赢了
            return Result.fail("支付失败，订单可能已超时取消");
        }
        return Result.ok("支付成功");
    }

    /**
     * 生成到店核销码：由订单号派生，同一订单重复生成结果一致（幂等），便于演示时手动输入。
     */
    private String genVerifyCode(long orderId) {
        String s = String.valueOf(orderId);
        String tail = s.length() >= 6 ? s.substring(s.length() - 6) : s;
        return "YX" + tail;
    }
}
