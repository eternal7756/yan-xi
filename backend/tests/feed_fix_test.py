# -*- coding: utf-8 -*-
"""验证「关注后主页 Feed 不显示」的修复：关注时补推博主历史笔记"""
import urllib.request, urllib.error, json, socket, subprocess, time

BASE = "http://127.0.0.1:8081"
MYSQL = ["C:\\Program Files\\MySQL\\MySQL Server 5.7\\bin\\mysql.exe",
         "-h127.0.0.1", "-uroot", "-proot", "hmdp", "-N", "-s", "-e"]
RDS = ("127.0.0.1", 6379)


def rcmd(cmd):
    s = socket.create_connection(RDS, 5)
    s.sendall(b"AUTH root\r\n"); s.recv(50)
    s.sendall((cmd + "\r\n").encode()); time.sleep(0.07)
    d = s.recv(8192); s.close(); return d.decode(errors="replace")


def zrange(k):
    d = rcmd("ZRANGE " + k + " 0 -1 WITHSCORES")
    parts = [x for x in d.split("\r\n") if x and not x.startswith("*")
             and not x.startswith("$") and not x.startswith(":")]
    return [(parts[i], parts[i + 1]) for i in range(0, len(parts) - 1, 2)]


def redis_get(k):
    d = rcmd("GET " + k)
    if d.startswith("$"):
        i = d.find("\r\n"); return d[i + 2:].rstrip("\r\n")
    return d.strip()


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
    r = http("POST", "/user/login", {"phone": phone, "code": code})
    return r.get("data") if r.get("success") else None


def p(t): print(t)


USER_B = 2  # 你关注的博主 id
tA = login("13686869696")
p("登录 A(13686869696, id=1): %s" % bool(tA))

p("\n=== 修复前：关注状态下收件箱 ===")
p("feed:1 = %s" % zrange("feed:1"))
f0 = http("GET", "/blog/of/follow", token=tA).get("data")
p("接口返回: %s" % ("空" if not f0 or not f0.get("list") else [b.get("title", "")[:16] for b in f0.get("list")]))

p("\n=== 触发补推：取关 → 重新关注 ===")
http("PUT", "/follow/%s/false" % USER_B, token=tA)
p("取关后 follows:1 = %s, feed:1 = %s" % (
    [x for x in rcmd("SMEMBERS follows:1").split("\r\n")
     if x and not x.startswith("*") and not x.startswith("$") and not x.startswith(":")],
    zrange("feed:1")))
http("PUT", "/follow/%s/true" % USER_B, token=tA)
p("重新关注后 follows:1 = %s" % (
    [x for x in rcmd("SMEMBERS follows:1").split("\r\n")
     if x and not x.startswith("*") and not x.startswith("$") and not x.startswith(":")],))
p("重新关注后 feed:1 = %s   <-- 博主的历史笔记已补推" % zrange("feed:1"))

p("\n=== 修复后：主页 Feed 接口 ===")
f1 = http("GET", "/blog/of/follow", token=tA).get("data")
if f1 and f1.get("list"):
    for b in f1["list"]:
        p("  笔记 id=%s 作者=%s 标题=%s" % (b.get("id"), b.get("userId"), b.get("title", "")[:24]))
    p("  minTime=%s offset=%s" % (f1.get("minTime"), f1.get("offset")))
else:
    p("  仍为空!")

p("\n=== 博主(用户2)的笔记总数（用于核对补推条数）===")
import subprocess as sp
out = sp.run(MYSQL + ["SELECT COUNT(*) FROM tb_blog WHERE user_id=%s;" % USER_B],
             capture_output=True, text=True).stdout.strip()
p("用户2 的笔记数 = %s" % out)
