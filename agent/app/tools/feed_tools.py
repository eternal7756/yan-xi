from app.tools._safe import tool_safe

from app.client.main_service import data, get


@tool_safe()
def query_feed(last_time: int = 0, offset: int = 0) -> str:
    """查询当前用户关注的学习动态(Feed)流，支持滚动分页。需要登录。

    翻页游标说明（重要，别传错）：后端按发布时间戳做滚动分页，不按动态 id。
    - last_time: 上一页结果里的 minTime（时间戳）。首次传 0，后端会从当前时间开始拉。
    - offset: 上一页结果里的 offset（同一时间戳内已跳过的条数）。首次传 0。
    翻下一页时，必须把上一页返回的 minTime 和 offset 原样传回来，否则会重复或漏掉动态。
    若返回「请先登录」类提示，如实告知用户先登录。"""
    resp = get(f"/moment/of/follow?lastId={last_time}&offset={offset}")
    return str(data(resp))
