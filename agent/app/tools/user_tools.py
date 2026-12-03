from app.tools._safe import tool_safe

from app.client.main_service import data, get, post


@tool_safe(tier="write")
def do_sign() -> str:
    """用户当日签到。返回签到结果。需要登录；匿名调用会返回「请先登录」提示。"""
    resp = post("/user/checkin")
    return str(data(resp))


@tool_safe()
def get_sign_count() -> str:
    """查询用户本月连续签到天数。需要登录；匿名调用会返回「请先登录」提示。"""
    resp = get("/user/checkin/count")
    return str(data(resp))
