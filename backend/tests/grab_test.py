# -*- coding: utf-8 -*-
"""阶段3 抢座端到端测试：单用户成功 / 一人一单 / 库存不足 / 并发超卖"""
import urllib.request, urllib.error, json, threading, time, socket, subprocess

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


def redis_get(key): return parse_bulk(rcmd("GET " + key))
def redis_set(key, val): return parse_bulk(rcmd("SET " + key + " " + str(val)))
def redis_del(key): return parse_bulk(rcmd("DEL " + key))


def http(method, path, data=None, token=None, timeout=10):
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


def send_code(phone):
    try:
        urllib.request.urlopen(urllib.request.Request(
            BASE + "/user/code?phone=" + phone, method="POST"), timeout=10).read()
    except Exception:
        pass


def login(phone):
    send_code(phone)
    code = redis_get("login:code:" + phone)
    if not code:
        return None
    res = http("POST", "/user/login", {"phone": phone, "code": code})
    return res.get("data") if res.get("success") else None


def db(sql):
    out = subprocess.run(MYSQL + [sql], capture_output=True, text=True, timeout=30)
    return out.stdout.strip()


def p(t): print(t)


# ============ 重置 ============
p("=== 重置（清空订单, DB/Redis 库存=100）===")
db("DELETE FROM tb_booking WHERE slot_id=2;")
db("UPDATE tb_slot_detail SET stock=100 WHERE slot_id=2;")
redis_del("slot:order:2")
redis_set("slot:stock:2", 100)
p("DB stock=%s  Redis stock=%s" % (db("SELECT stock FROM tb_slot_detail WHERE slot_id=2;"), redis_get("slot:stock:2")))

# ============ 1. 单用户成功 ============
p("\n=== 1) 单用户抢座（期望返回 orderId）===")
token1 = login("13686869696")
p("登录 token 长度: %s" % (len(token1) if token1 else 0))
r1 = http("POST", "/booking/reserve/2", token=token1)
p("抢座返回: %s" % r1)
time.sleep(1.5)  # 等异步落库
p("异步落库后 -> Redis stock=%s  DB订单数=%s  DB stock=%s"
  % (redis_get("slot:stock:2"),
     db("SELECT COUNT(*) FROM tb_booking WHERE slot_id=2;"),
     db("SELECT stock FROM tb_slot_detail WHERE slot_id=2;")))

# ============ 2. 一人一单 ============
p("\n=== 2) 同一用户重复抢座（期望 不能重复下单）===")
r2 = http("POST", "/booking/reserve/2", token=token1)
p("返回: %s" % r2)

# ============ 3. 库存不足 ============
p("\n=== 3) 库存不足（Redis 库存置 0，新用户抢座）===")
redis_set("slot:stock:2", 0)
token2 = login("13838411438")
r3 = http("POST", "/booking/reserve/2", token=token2)
p("返回: %s" % r3)

# ============ 4. 并发超卖 ============
p("\n=== 4) 并发超卖（DB与Redis库存均=5, 10个不同用户并发）===")
db("DELETE FROM tb_booking WHERE slot_id=2;")
db("UPDATE tb_slot_detail SET stock=5 WHERE slot_id=2;")
redis_del("slot:order:2")
redis_set("slot:stock:2", 5)
phones = ["13686869696", "13838411438", "13456789011", "13456789001", "13456762069",
          "13688668889", "13688668890", "13688668891", "13688668892", "13688668893"]
tokens = [login(ph) for ph in phones]
p("已登录用户数: %d" % sum(1 for t in tokens if t))


def seck(u): return http("POST", "/booking/reserve/2", token=u)


ress = [None] * len(tokens)
lock = threading.Lock()


def worker(i):
    r = seck(tokens[i])
    with lock: ress[i] = r


ths = [threading.Thread(target=worker, args=(i,)) for i in range(len(tokens))]
[t.start() for t in ths]; [t.join() for t in ths]
ok = sum(1 for x in ress if x and x.get("success"))
p("并发结果: 成功=%d / 总数=%d" % (ok, len(ress)))
for i, x in enumerate(ress):
    p("  user%d -> %s" % (i, (x.get("errorMsg") if not x.get("success") else "OK " + str(x.get("data")))))
time.sleep(2)  # 等异步落库
final_stock = redis_get("slot:stock:2")
final_cnt = db("SELECT COUNT(*) FROM tb_booking WHERE slot_id=2;")
final_dbstock = db("SELECT stock FROM tb_slot_detail WHERE slot_id=2;")
p("最终 -> Redis stock=%s  DB订单数=%s  DB stock=%s" % (final_stock, final_cnt, final_dbstock))
p("超卖判定: 订单数(=%s) <= 库存(=5) 且 DB stock(=%s) >= 0 ? %s"
  % (final_cnt, final_dbstock, int(final_cnt) <= 5 and int(final_dbstock) >= 0))
