# -*- coding: utf-8 -*-
"""验证抢座事务链路：1) 新增抢座时段即写 Redis 库存  2) @Transactional 代理事务落库"""
import urllib.request, urllib.error, json, time, socket, subprocess

BASE = "http://127.0.0.1:8081"
MYSQL = ["C:\\Program Files\\MySQL\\MySQL Server 5.7\\bin\\mysql.exe",
         "-h127.0.0.1", "-uroot", "-proot", "hmdp", "-N", "-s", "-e"]
RDS = ("127.0.0.1", 6379)


def rcmd(cmd):
    s = socket.create_connection(RDS, 5)
    s.sendall(b"AUTH root\r\n"); s.recv(50)
    s.sendall((cmd + "\r\n").encode()); time.sleep(0.06)
    d = s.recv(8192); s.close(); return d


def parse_bulk(d):
    if d.startswith(b"$"):
        idx = d.find(b"\r\n")
        if idx != -1:
            v = d[idx + 2:]
            if v.endswith(b"\r\n"): v = v[:-2]
            return v.decode(errors="replace")
    if d.startswith(b"+"): return d[1:].decode(errors="replace")
    if d.startswith(b":"): return d[1:].decode(errors="replace")
    return d.decode(errors="replace")


def redis_get(k): return parse_bulk(rcmd("GET " + k))
def redis_set(k, v): return parse_bulk(rcmd("SET " + k + " " + str(v)))


def http(method, path, data=None, token=None, timeout=15):
    headers = {"Content-Type": "application/json; charset=utf-8"}
    if token: headers["authorization"] = token
    body = json.dumps(data).encode("utf-8") if data is not None else None
    req = urllib.request.Request(BASE + path, data=body, headers=headers, method=method)
    try:
        resp = urllib.request.urlopen(req, timeout=timeout).read().decode("utf-8")
    except urllib.error.HTTPError as e:
        resp = e.read().decode("utf-8")
    except Exception as e:
        return {"success": False, "errorMsg": str(e)}
    try: return json.loads(resp)
    except Exception: return {"raw": resp}


def login(phone):
    try:
        urllib.request.urlopen(urllib.request.Request(
            BASE + "/user/code?phone=" + phone, method="POST"), timeout=10).read()
    except Exception:
        pass
    code = redis_get("login:code:" + phone)
    if not code: return None
    res = http("POST", "/user/login", {"phone": phone, "code": code})
    return res.get("data") if res.get("success") else None


def db(sql):
    return subprocess.run(MYSQL + [sql], capture_output=True, text=True, timeout=30).stdout.strip()


def p(t): print(t)


TITLE = "course-preheat-test"
# 清理上一轮测试数据
db("DELETE FROM tb_slot WHERE title='%s';" % TITLE)

p("=== 登录 ===")
token = login("13686869696")
p("token 长度: %s" % (len(token) if token else 0))

p("\n=== 1) 库存预热：新增抢座时段 → Redis 应自动写入库存 ===")
slot = {
    "spaceId": 1, "title": TITLE, "subTitle": "preheat-on-create",
    "rules": "full20minus5", "payValue": 20, "actualValue": 5,
    "type": 1, "status": 1, "stock": 50,
    "beginTime": "2026-10-01T00:00:00", "endTime": "2026-12-31T23:59:59"
}
r = http("POST", "/slot", slot, token=token)
p("新增抢座时段返回: %s" % r)
vid = db("SELECT id FROM tb_slot WHERE title='%s' LIMIT 1;" % TITLE)
p("新券 id = %s" % vid)
if not vid:
    p("!! 新增券失败，终止测试")
    raise SystemExit(1)
db_stock = db("SELECT stock FROM tb_slot_detail WHERE slot_id=%s;" % vid)
redis_stock = redis_get("slot:stock:" + vid)
p("DB stock=%s   Redis slot:stock:%s=%s" % (db_stock, vid, redis_stock))
p("预热判定（新增即写 Redis）: %s" % ("通过" if redis_stock == "50" else "未写入!"))

p("\n=== 2) 事务落库：抢座 → 异步落库（@Transactional + AopContext 代理）===")
r2 = http("POST", "/booking/reserve/" + vid, token=token)
p("抢座返回: %s" % r2)
time.sleep(1.8)
cnt = db("SELECT COUNT(*) FROM tb_booking WHERE slot_id=%s;" % vid)
dbs = db("SELECT stock FROM tb_slot_detail WHERE slot_id=%s;" % vid)
rs = redis_get("slot:stock:" + vid)
p("落库后 -> DB订单数=%s  DB stock=%s  Redis stock=%s" % (cnt, dbs, rs))
p("事务判定（订单入库=事务代理生效）: %s" % ("通过" if cnt == "1" and dbs == "49" else "异常!"))

p("\n=== 3) 一人一单（应 不能重复下单）===")
r3 = http("POST", "/booking/reserve/" + vid, token=token)
p("重复抢座返回: %s" % r3)

p("\n=== 4) 库存不足（Redis 置 0）===")
redis_set("slot:stock:" + vid, 0)
token2 = login("13838411438")
r4 = http("POST", "/booking/reserve/" + vid, token=token2)
p("库存不足返回: %s" % r4)
