from app.tools._safe import tool_safe

from app.client.main_service import data, get, request_location_ctx, request_token_ctx
from app.config import settings
from app.profile import get_or_build_profile


def _pick(resp):
    if isinstance(resp, dict):
        return resp.get("data", resp)
    return resp


@tool_safe()
def search_nearby_spaces(x: float | None = None, y: float | None = None,
                        type_id: int = 0) -> str:
    """根据用户位置查找附近的学习空间（真实半径 5km）。

    参数：type_id 空间类型(0=全部，可省略)。
    重要：x(经度)、y(纬度) 均可省略！省略时系统自动注入「用户当前位置」（由前端浏览器定位透传），
    若仍未拿到定位则使用默认城市中心（杭州）。因此调用本工具时【禁止】向用户询问经纬度坐标，
    直接 search_nearby_spaces() 或仅传 radius/type_id 即可。
    返回若干空间的 id / 名称 / 距离 / 标签。注意：若最终结果是以默认城市中心(杭州)计算的，
    返回文本开头会有提示，请如实告诉用户「未能获取您的位置，以下为杭州附近的结果」。"""
    lng, lat = x, y
    src = "param"
    if lng is None or lat is None:
        loc = request_location_ctx.get()  # (lng, lat) 或 None
        if loc:
            lng, lat = loc
            src = "browser"
    if lng is None or lat is None:
        lng, lat = settings.default_lng, settings.default_lat
        src = "default"
    # 主服务 /space/nearby 用 x/y 做 Redis GEO 查询（真实半径 5km），按距离升序返回。
    resp = get(f"/space/nearby?typeId={type_id}&x={lng}&y={lat}")
    prefix = (
        "（未能获取您的位置，以下为默认城市「杭州」中心附近的结果，距离仅供参考）\n"
        if src == "default" else ""
    )
    return prefix + str(data(resp))


@tool_safe()
def browse_spaces_by_type(type_id: int = 0) -> str:
    """按空间类型浏览学习空间列表（不依赖用户位置，适合「看看都有哪些自习室/书房」类需求）。
    type_id: 空间类型(0=全部)。返回空间的 id / 名称 / 地址 / 标签。"""
    resp = get(f"/space/of/type?typeId={type_id}")
    return str(data(resp))


@tool_safe()
def get_space_detail(space_id: int) -> str:
    """查询某个学习空间的详情（名称、地址、标签、评分等）。space_id: 空间主键 id。"""
    resp = get(f"/space/{space_id}")
    return str(data(resp))


@tool_safe()
def recommend_spaces(x: float | None = None, y: float | None = None,
                     type_id: int = 0) -> str:
    """个性化推荐学习空间：结合用户的历史预约与签到习惯，推荐附近最合适的学习空间。
    当用户说『推荐』『有什么适合我的』『去哪学习好』『帮我选一个』时优先用本工具，
    而不是 search_nearby_spaces。坐标 x(经度)/y(纬度) 可省略（同 search_nearby_spaces 自动注入）；
    type_id 空间类型(0=全部)。需要登录才能给出个性化建议；匿名时退回普通附近列表并提示先登录。"""
    token = request_token_ctx.get()
    profile = get_or_build_profile(token) if token else None
    nearby = search_nearby_spaces.invoke({"x": x, "y": y, "type_id": type_id})
    if not profile:
        return nearby + "\n（登录后即可获得基于你历史预约与签到习惯的个性化推荐）"
    names = "、".join(s.get("name", "") for s in profile.get("booked_spaces", [])[:5]) or "暂无"
    streak = profile.get("sign_streak", 0)
    prefix = (
        f"[用户偏好画像] 该用户之前预约过的学习空间：{names}；"
        f"本月已连续签到 {streak} 天。"
        f"请在推荐时优先考虑与用户已预约空间风格/类型相近的选项，并结合其到店学习习惯给出建议。\n"
        f"[指令] 请在回答中显式点出以上用户画像（常去空间、连续签到天数），让推荐有据可依；不要只罗列列表。\n"
    )
    return prefix + nearby
