"""工具分级测试：验证 11 个工具的分级标注与异常兜底未被破坏。

运行：./.venv/Scripts/python.exe -m tests.test_tool_tiers
"""
import sys

from app.tools._safe import TOOL_TIERS, describe_tiers, tool_safe
from app.tools.booking_tools import create_booking, get_my_bookings
from app.tools.slot_tools import get_space_slots
from app.tools.feed_tools import query_feed
from app.tools.rag_tool import faq_lookup
from app.tools.space_tools import (browse_spaces_by_type, get_space_detail,
                                   recommend_spaces, search_nearby_spaces)
from app.tools.user_tools import do_sign, get_sign_count

checks = []


def check(name, cond, detail=""):
    checks.append(bool(cond))
    print(f"[{'PASS' if cond else 'FAIL'}] {name}" + (f"  {detail}" if detail else ""))


# 1) 11 个工具全部登记，分级正确
check("11 个工具全部登记分级", len(TOOL_TIERS) == 11, str(len(TOOL_TIERS)))
check("create_booking 标为需确认", TOOL_TIERS.get("create_booking") == "confirm")
check("do_sign 标为写入", TOOL_TIERS.get("do_sign") == "write")
read_tools = {"get_my_bookings", "get_sign_count", "search_nearby_spaces",
              "browse_spaces_by_type", "get_space_detail", "recommend_spaces",
              "get_space_slots", "query_feed", "faq_lookup"}
check("其余 9 个标为只读", all(TOOL_TIERS.get(n) == "read" for n in read_tools))

# 2) 分级标签注入工具描述（模型可见）
check("下单描述带需确认标签", create_booking.description.startswith("[写入·需二次确认]"))
check("签到描述带写入标签", do_sign.description.startswith("[写入]"))
check("查询描述带只读标签", search_nearby_spaces.description.startswith("[只读]"))

# 3) 分级清单文本可用
desc = describe_tiers()
check("分级清单含三类", "只读工具" in desc and "写入工具" in desc and "写入需确认工具" in desc, desc[:60])

# 4) 异常兜底仍生效（分级不能破坏原有 tool_safe 行为）
@tool_safe(tier="write")
def _boom():
    raise RuntimeError("intentional")
check("写入工具异常被兜底为友好文案", _boom.invoke({}).startswith("⚠️"))

# 5) 未登记分级的工具默认 read
@tool_safe()
def _plain():
    return "ok"
check("默认分级为只读", TOOL_TIERS.get("_plain") == "read")

failed = checks.count(False)
print(f"\n{len(checks) - failed}/{len(checks)} 通过")
sys.exit(1 if failed else 0)
