# -*- coding: utf-8 -*-
"""P2 自测脚本：阶段6 附近商户 GEO + 阶段7 UV 统计（HyperLogLog）。
直接打 8082 端口的后端（不占用 IDEA 的 8081）。
"""
import sys, json, urllib.request, urllib.error
# 需要 resp 辅助类；可从测试工具目录引入

BASE = "http://127.0.0.1:8082"
TOKEN = ""  # 运行时填入自己的登录 token
USER_ID = 1
R = Resp("127.0.0.1", 6379, "root")


def http(method, path, token=None, data=None):
    url = BASE + path
    body = json.dumps(data).encode() if data is not None else None
    req = urllib.request.Request(url, data=body, method=method)
    if token:
        req.add_header("authorization", token)
    if body:
        req.add_header("Content-Type", "application/json")
    try:
        with urllib.request.urlopen(req, timeout=10) as resp:
            return resp.status, resp.read().decode("utf-8")
    except urllib.error.HTTPError as e:
        return e.code, e.read().decode("utf-8")


def ok(cond, msg):
    print(("  PASS " if cond else "  FAIL ") + msg)
    return cond


print("===== 阶段6：附近商户 GEO =====")
# 取 typeId=1 的一个空间坐标作为"当前位置"
st, body = http("GET", "/space/of/type?typeId=1&current=1")
data = json.loads(body)
spaces = data.get("data") or []
assert spaces, "of/type 返回为空，无法取坐标"
ref = spaces[0]
x, y = ref["x"], ref["y"]
print("参照空间: id=%s typeId=%s x=%s y=%s" % (ref["id"], ref["typeId"], x, y))

# 1) 以参照点查询附近（current=1）
st, body = http("GET", "/space/nearby?typeId=1&x=%s&y=%s&current=1" % (x, y))
print("of/location current=1:", st, body[:300])
data = json.loads(body)
lst = data.get("data") or []
ok(st == 200 and len(lst) > 0, "附近商户查询返回非空")

# 2) 距离字段已填充，且参照点自身距离≈0、且按升序
has_distance = all(("distance" in s and s["distance"] is not None) for s in lst)
ok(has_distance, "每条记录都带 distance 字段")
dists = [s["distance"] for s in lst]
ok(dists == sorted(dists), "结果按距离升序: %s" % dists[:3])
ref_in = any(s["id"] == ref["id"] for s in lst)
ok(ref_in, "参照点自身出现在结果中(距离≈0)")

# 3) 分页：type1 共 9 个，DEFAULT_PAGE_SIZE=5 → page1=5, page2=4, page3=0
st1, b1 = http("GET", "/space/nearby?typeId=1&x=%s&y=%s&current=1" % (x, y))
st2, b2 = http("GET", "/space/nearby?typeId=1&x=%s&y=%s&current=2" % (x, y))
st3, b3 = http("GET", "/space/nearby?typeId=1&x=%s&y=%s&current=3" % (x, y))
n1 = len((json.loads(b1).get("data")) or [])
n2 = len((json.loads(b2).get("data")) or [])
n3 = len((json.loads(b3).get("data")) or [])
print("分页: page1=%d page2=%d page3=%d" % (n1, n2, n3))
ok(n1 == 5 and n2 == 4 and n3 == 0, "分页正确(5/4/0)")

# 4) 参数缺失应 400 fail
st, body = http("GET", "/space/nearby?typeId=1")
ok(st == 200 and json.loads(body).get("success") is False, "缺坐标参数返回 fail")

print("\n===== 阶段7：UV 统计（HyperLogLog） =====")
space_id = ref["id"]
today = __import__("datetime").datetime.now().strftime("%Y%m%d")
uv_key = "hot:space:%s:%s" % (space_id, today)

# 游客访问（无 token）：不应记录 UV，且不报错
st, body = http("GET", "/space/%s" % space_id)
ok(st == 200, "游客访问详情页正常返回")
uv_after_guest = R.cmd("PFCOUNT", uv_key) if R.cmd("EXISTS", uv_key) else 0
print("游客访问后 UV=%s" % uv_after_guest)

# 登录用户访问（带 token）：应记录 UV
st, body = http("GET", "/space/%s" % space_id, TOKEN)
ok(st == 200, "登录用户访问详情页正常返回")
uv_after_login = R.cmd("PFCOUNT", uv_key)
print("登录访问后 UV=%s" % uv_after_login)
ok(uv_after_login >= 1, "登录用户已计入 UV (>=1)")

# 同一用户多次访问，UV 不重复计数（HyperLogLog 去重）
http("GET", "/space/%s" % space_id, TOKEN)
http("GET", "/space/%s" % space_id, TOKEN)
uv_dedup = R.cmd("PFCOUNT", uv_key)
ok(uv_dedup == uv_after_login, "同一用户重复访问 UV 不增长 (%s)" % uv_dedup)

# 查询 UV 接口
st, body = http("GET", "/space/uv/%s" % space_id)
print("uv 接口:", st, body)
uv_api = json.loads(body).get("data")
ok(st == 200 and uv_api == uv_dedup, "UV 接口返回值与 PFCOUNT 一致 (%s)" % uv_api)

print("\n===== 全部自测完成 =====")
