# -*- coding: utf-8 -*-
"""P1 端到端测试：阶段4 动态点赞排行榜 + 阶段5 关注 Feed 流"""
import urllib.request, urllib.error, json, time, socket, subprocess

BASE = "http://127.0.0.1:8081"
MYSQL = ["C:\\Program Files\\MySQL\\MySQL Server 5.7\\bin\\mysql.exe",
         "-h127.0.0.1", "-uroot", "-proot", "hmdp", "-N", "-s", "-e"]
RDS = ("127.0.0.1", 6379)


def rcmd(cmd):
    s = socket.create_connection(RDS, 5)
    s.sendall(b"AUTH root\r\n"); s.recv(50)
    s.sendall((cmd + "\r\n").encode()); time.sleep(0.07)
    d = s.recv(8192); s.close(); return d.decode(errors="replace")


def redis_get(k):
    d = rcmd("GET " + k)
    if d.startswith("$"):
        i = d.find("\r\n")
        return d[i + 2:].rstrip("\r\n")
    return d.strip()


def zrange(k):
    """返回 [(member, score), ...] 按 score 升序"""
    d = rcmd("ZRANGE " + k + " 0 -1 WITHSCORES")
    parts = [x for x in d.split("\r\n") if x and not x.startswith("*") and not x.startswith("$")
             and not x.startswith(":")]
    out = []
    for i in range(0, len(parts) - 1, 2):
        out.append((parts[i], parts[i + 1]))
    return out


def smembers(k):
    d = rcmd("SMEMBERS " + k)
    return [x for x in d.split("\r\n") if x and not x.startswith("*") and not x.startswith("$")
            and not x.startswith(":")]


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


def db(sql):
    return subprocess.run(MYSQL + [sql], capture_output=True, text=True, timeout=30).stdout.strip()


def p(t): print(t)


# ---------- 准备用户 ----------
PHONE_A, PHONE_B, PHONE_C = "13686869696", "13838411438", "13456789011"
tA, tB, tC = login(PHONE_A), login(PHONE_B), login(PHONE_C)
idA = db("SELECT id FROM tb_user WHERE phone='%s';" % PHONE_A)
idB = db("SELECT id FROM tb_user WHERE phone='%s';" % PHONE_B)
idC = db("SELECT id FROM tb_user WHERE phone='%s';" % PHONE_C)
p("用户: A=%s B=%s C=%s  登录状态: %s" % (idA, idB, idC, bool(tA and tB and tC)))

# ============ 阶段4：动态 + 点赞 ============
p("\n===== 阶段4 动态 + 点赞排行榜 =====")
blog = {"spaceId": 1, "title": "P1test-note", "content": "动态测试内容",
        "images": "", "liked": 0, "comments": 0}
r = http("POST", "/blog", blog, token=tA)
bid = r.get("data")
p("1) A 发布笔记 -> id=%s" % bid)

d1 = http("GET", "/blog/" + str(bid), token=tA).get("data", {})
p("2) 详情 isLike(应 False) = %s" % d1.get("isLike"))

http("PUT", "/blog/like/" + str(bid), token=tA)
d2 = http("GET", "/blog/" + str(bid), token=tA).get("data", {})
p("3) A 点赞后 isLike(应 True) = %s, DB liked = %s"
  % (d2.get("isLike"), db("SELECT liked FROM tb_blog WHERE id=%s;" % bid)))
p("   Redis blog:liked:%s = %s" % (bid, zrange("blog:liked:" + str(bid))))

http("PUT", "/blog/like/" + str(bid), token=tA)
d3 = http("GET", "/blog/" + str(bid), token=tA).get("data", {})
p("4) A 再点(取消) isLike(应 False) = %s, DB liked = %s"
  % (d3.get("isLike"), db("SELECT liked FROM tb_blog WHERE id=%s;" % bid)))

# 幂等：连点 3 次（点->取消->点）应只加 1
http("PUT", "/blog/like/" + str(bid), token=tA)
http("PUT", "/blog/like/" + str(bid), token=tA)
http("PUT", "/blog/like/" + str(bid), token=tA)
p("5) 连点3次(点/取消/点) DB liked(应 1) = %s"
  % db("SELECT liked FROM tb_blog WHERE id=%s;" % bid))

# 排行榜：B、C 依次点赞（A 已点赞）
http("PUT", "/blog/like/" + str(bid), token=tB); time.sleep(0.05)
http("PUT", "/blog/like/" + str(bid), token=tC); time.sleep(0.05)
likes = http("GET", "/blog/likes/" + str(bid), token=tA).get("data", [])
p("6) 点赞排行榜 Top5 = %s  (A=%s B=%s C=%s)" % ([u.get("id") for u in likes], idA, idB, idC))
p("   期望顺序: 后点的排前面 -> [%s, %s, %s]" % (idC, idB, idA))

# ============ 阶段5：关注 + Feed ============
p("\n===== 阶段5 关注 + Feed 流 =====")
http("PUT", "/follow/%s/true" % idB, token=tA)
p("1) A 关注 B -> isFollow = %s, Redis follows:%s = %s"
  % (http("GET", "/follow/or/not/" + idB, token=tA).get("data"), idA, smembers("follows:" + idA)))
http("PUT", "/follow/%s/true" % idC, token=tA)
p("2) A 再关注 C -> Redis follows:%s = %s" % (idA, smembers("follows:" + idA)))
http("PUT", "/follow/%s/false" % idB, token=tA)
p("3) A 取关 B -> isFollow = %s, Redis follows:%s = %s"
  % (http("GET", "/follow/or/not/" + idB, token=tA).get("data"), idA, smembers("follows:" + idA)))

# 共同关注：A 关注 {C}, C 关注 {B} -> 交集应为 B
http("PUT", "/follow/%s/true" % idB, token=tC)
http("PUT", "/follow/%s/true" % idB, token=tA)  # A 重新关注 B
common = http("GET", "/follow/common/" + idC, token=tA).get("data", [])
p("4) A与C共同关注(A关注B,C; C关注B) -> %s  期望 [%s]" % ([u.get("id") for u in common], idB))

# Feed：B 关注 A，A 发新笔记应推给 B
http("PUT", "/follow/%s/true" % idA, token=tB)
r2 = http("POST", "/blog", {"spaceId": 1, "title": "P1test-feed", "content": "Feed推送测试",
                            "images": "", "liked": 0, "comments": 0}, token=tA)
bid2 = r2.get("data")
p("5) B 关注 A 后, A 发笔记 id=%s -> Redis feed:%s = %s" % (bid2, idB, zrange("feed:" + idB)))
feed = http("GET", "/blog/of/follow", token=tB).get("data")
p("6) B 查 Feed -> minTime=%s offset=%s 条数=%s"
  % (feed.get("minTime"), feed.get("offset"), len(feed.get("list", []))))
p("   笔记标题: %s" % [b.get("title") for b in feed.get("list", [])])
# 滚动分页：用上次的 minTime 再拉一页，应无新内容（或不重复）
if feed.get("minTime"):
    feed2 = http("GET", "/blog/of/follow?lastId=%s&offset=%s" % (feed.get("minTime"), feed.get("offset")), token=tB)
    d = feed2.get("data")
    p("7) 第二页(带 lastId/offset) -> %s" % ("空(无更多)" if not d or not d.get("list") else
                                            [b.get("title") for b in d.get("list")]))

# ---------- 清理 ----------
p("\n===== 清理测试数据 =====")
db("DELETE FROM tb_blog WHERE title IN ('P1test-note','P1test-feed');")
db("DELETE FROM tb_follow WHERE user_id IN (%s,%s,%s) AND follow_user_id IN (%s,%s,%s);"
   % (idA, idB, idC, idA, idB, idC))
rcmd("DEL blog:liked:%s" % bid)
rcmd("DEL follows:%s" % idA); rcmd("DEL follows:%s" % idB); rcmd("DEL follows:%s" % idC)
rcmd("DEL feed:%s" % idA); rcmd("DEL feed:%s" % idB); rcmd("DEL feed:%s" % idC)
p("已清理测试笔记、关注关系与相关 Redis 键")
