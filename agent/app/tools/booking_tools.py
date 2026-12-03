from app.tools._safe import tool_safe

from app.client.main_service import data, get, post


@tool_safe()
def get_my_bookings() -> str:
    """查询当前用户的预约（订单）列表。需要登录；若返回「请先登录」类提示，如实告知用户先登录。"""
    resp = get("/booking/list")
    return str(data(resp))


@tool_safe(tier="confirm")
def create_booking(slot_id: int) -> str:
    """抢座预约某个可预约时段，会产生真实订单（待支付状态）。

    调用前必须先通过 get_space_slots 确认目标时段存在且有余量。
    slot_id: 可抢座位主键 id。需要登录；匿名调用会返回「请先登录」提示。"""
    resp = post(f"/booking/reserve/{slot_id}")
    return str(data(resp))
