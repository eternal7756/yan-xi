from app.tools._safe import tool_safe

from app.client.main_service import data, get


@tool_safe()
def get_space_slots(space_id: int) -> str:
    """查询某个学习空间下可预约的座位时段列表（含每个时段的剩余座位与起止时间）。
    space_id: 空间主键 id。"""
    resp = get(f"/slot/list/{space_id}")
    return str(data(resp))
