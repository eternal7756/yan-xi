"""研席 Agent 离线评测：L1 检索层 / L2 工具层 / L3 回答层。

用法：
    python -m tests.eval --tag baseline            # 默认只跑 L1（快，纯 embedding）
    python -m tests.eval --tag baseline --full     # L1 + L2 + L3（真跑 Agent，慢且耗 GLM token）

设计取舍：
  - L1 是 rerank 优化的直接依据，纯向量召回，不调 LLM，默认跑；
  - L2/L3 要跑完整 ReAct（多次 GLM 调用 + 业务接口），放 --full 开关，避免每次基线都烧钱；
  - 用例来自 tests/eval_cases.json；报告写 tests/reports/{tag}.json；
  - 若 reports 下已有 baseline.json，--full 跑完会自动出对比表。
"""
import argparse
import json
import os
import sys
import time

CASES_FILE = os.path.join(os.path.dirname(__file__), "eval_cases.json")
REPORTS_DIR = os.path.join(os.path.dirname(__file__), "reports")

# GLM 免费/共享额度有速率限制，密集跑 Agent 必踩 429。
# 评测是对离线脚本，用指数退避 + 用例间隔把请求压到限流线以下，不碰业务代码。
_RETRY_WAIT = (3, 6, 12, 24)   # 429 重试退避秒数
_INTER_CASE_GAP = 3.0          # 相邻 Agent 用例间隔（秒）


def _retry_on_429(fn, *, label=""):
    """遇到 httpx 429 按退避表重试；其它异常原样抛出。"""
    import httpx
    for attempt, wait in enumerate((*_RETRY_WAIT, 0)):
        try:
            return fn()
        except httpx.HTTPStatusError as e:
            if e.response.status_code != 429 or attempt == len(_RETRY_WAIT):
                raise
            print(f"    [429] {label} 第 {attempt + 1} 次限流，退避 {wait}s 后重试")
            time.sleep(wait)


def _agent_gap():
    """用例之间留间隔，避免连续请求触顶智谱限流。"""
    time.sleep(_INTER_CASE_GAP)


def load_cases():
    with open(CASES_FILE, encoding="utf-8") as f:
        return json.load(f)


# ---------- L1 检索层：Recall@3 / MRR ----------
def eval_retrieval(cases, k=3):
    from app.rag.retriever import get_retriever
    retriever = get_retriever()
    if retriever is None:
        raise RuntimeError("向量库未初始化，请先运行 python -m app.rag.ingest")

    rag_cases = [c for c in cases if c["kind"] in ("rag", "boundary") and c.get("expect_section")]
    hit = 0
    rr_sum = 0.0
    details = []
    for c in rag_cases:
        docs = retriever.invoke(c["q"])
        sections = [d.metadata.get("section") for d in docs[:k]]
        expect = c["expect_section"]
        rank = next((i + 1 for i, s in enumerate(sections) if s == expect), 0)
        if rank:
            hit += 1
            rr_sum += 1.0 / rank
        details.append({
            "id": c["id"], "q": c["q"], "expect": expect,
            "top": sections, "rank": rank, "hit": bool(rank),
        })
    n = len(rag_cases)
    return {
        "count": n,
        "recall@k": round(hit / n, 4) if n else 0.0,
        "mrr": round(rr_sum / n, 4) if n else 0.0,
        "k": k,
        "details": details,
    }


# ---------- L2 工具层：工具名准确率 ----------
def eval_tools(cases):
    """用 agent.stream(stream_mode=updates) 抓 tools 节点的 ToolMessage.name。"""
    from app.agent import get_agent
    tool_cases = [c for c in cases if c["kind"] == "tool"]
    agent = get_agent()
    hit = 0
    details = []
    for c in tool_cases:
        called = []
        error = None
        try:
            def run():
                names = []
                for node_update in agent.stream(
                    {"messages": [("user", c["q"])]},
                    config={"configurable": {"thread_id": "eval-tool-" + c["id"]}},
                    stream_mode="updates",
                ):
                    for _node, state in node_update.items():
                        for m in state.get("messages", []):
                            name = getattr(m, "name", None)
                            if name and type(m).__name__ == "ToolMessage" and name not in names:
                                names.append(name)
                return names
            called = _retry_on_429(run, label=c["id"])
        except Exception as e:
            error = f"{type(e).__name__}: {str(e)[:80]}"
        ok = c["expect_tool"] in called and c.get("must_not_tool") not in called
        if ok:
            hit += 1
        details.append({
            "id": c["id"], "q": c["q"],
            "expect": c["expect_tool"], "called": called, "ok": ok,
            **({"error": error} if error else {}),
        })
        _agent_gap()
    n = len(tool_cases)
    return {
        "count": n,
        "tool_accuracy": round(hit / n, 4) if n else 0.0,
        "details": details,
    }


# ---------- L3 回答层：关键词命中（基于期望章节的文档事实） ----------
def eval_answers(cases):
    """跑完整 Agent，检查回答是否包含用例自带的 must_include 关键词。

    用例没写 must_include 的跳过——比 LLM-as-judge 稳定、零额外成本，
    后续想加事实断言直接在 eval_cases.json 里补关键词即可。
    """
    from app.agent import get_agent
    answer_cases = [c for c in cases if c.get("must_include")]
    if not answer_cases:
        return {"count": 0, "skipped": "用例中暂无 must_include 字段", "details": []}
    agent = get_agent()
    hit = 0
    details = []
    for c in answer_cases:
        try:
            def run():
                res = agent.invoke(
                    {"messages": [("user", c["q"])]},
                    config={"configurable": {"thread_id": "eval-ans-" + c["id"]}},
                )
                for m in reversed(res.get("messages", [])):
                    if type(m).__name__ == "AIMessage" and isinstance(m.content, str) and m.content.strip():
                        return m.content
                return ""
            reply = _retry_on_429(run, label=c["id"])
            missing = [w for w in c["must_include"] if w not in reply]
            ok = not missing
            if ok:
                hit += 1
            details.append({"id": c["id"], "q": c["q"], "missing": missing, "ok": ok})
        except Exception as e:
            details.append({"id": c["id"], "q": c["q"],
                            "error": f"{type(e).__name__}: {str(e)[:80]}", "ok": False})
        _agent_gap()
    n = len(answer_cases)
    return {
        "count": n,
        "fact_hit_rate": round(hit / n, 4) if n else 0.0,
        "details": details,
    }


def print_summary(tag, report):
    print(f"\n===== 评测报告 [{tag}] =====")
    l1 = report.get("L1_retrieval", {})
    if l1:
        print(f"L1 检索层  Recall@{l1.get('k', 3)} = {l1.get('recall@k', 0):.2%}"
              f"   MRR = {l1.get('mrr', 0):.4f}   用例 {l1.get('count', 0)} 条")
        bad = [d for d in l1.get("details", []) if not d["hit"]]
        if bad:
            print("  未命中:")
            for d in bad:
                print(f"    - {d['id']} {d['q']}  期望={d['expect']}  实得={d['top']}")
    l2 = report.get("L2_tools")
    if l2 and l2.get("count"):
        print(f"L2 工具层  准确率 = {l2.get('tool_accuracy', 0):.2%}   用例 {l2['count']} 条")
    l3 = report.get("L3_answers")
    if l3 and l3.get("count"):
        print(f"L3 回答层  事实命中 = {l3.get('fact_hit_rate', 0):.2%}   用例 {l3['count']} 条")
    elif l3 and l3.get("skipped"):
        print(f"L3 回答层  跳过（{l3['skipped']}）")


def print_compare(tag, report):
    """若已有 baseline 报告，输出对比表。"""
    base_path = os.path.join(REPORTS_DIR, "baseline.json")
    if tag == "baseline" or not os.path.exists(base_path):
        return
    with open(base_path, encoding="utf-8") as f:
        base = json.load(f)
    b1, c1 = base.get("L1_retrieval", {}), report.get("L1_retrieval", {})
    if not b1 or not c1:
        return
    print(f"\n===== 对比 baseline → {tag} =====")
    print(f"Recall@{c1.get('k',3)}: {b1.get('recall@k',0):.2%} → {c1.get('recall@k',0):.2%}")
    print(f"MRR:              {b1.get('mrr',0):.4f} → {c1.get('mrr',0):.4f}")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--tag", default="baseline", help="本次运行标签，报告名 {tag}.json")
    ap.add_argument("--full", action="store_true", help="连 L2/L3 一起跑（真跑 Agent，慢且耗 token）")
    ap.add_argument("--k", type=int, default=3, help="Recall@k 的 k，默认 3")
    args = ap.parse_args()

    data = load_cases()
    cases = data["cases"]
    os.makedirs(REPORTS_DIR, exist_ok=True)

    t0 = time.time()
    print(f"开始评测 [{args.tag}]  用例 {len(cases)} 条  full={args.full}")
    report = {"tag": args.tag, "created": time.strftime("%Y-%m-%d %H:%M:%S")}
    report["L1_retrieval"] = eval_retrieval(cases, k=args.k)
    if args.full:
        print("  L2 工具层...")
        report["L2_tools"] = eval_tools(cases)
        print("  L3 回答层...")
        report["L3_answers"] = eval_answers(cases)
    report["elapsed_sec"] = round(time.time() - t0, 2)

    out = os.path.join(REPORTS_DIR, args.tag + ".json")
    with open(out, "w", encoding="utf-8") as f:
        json.dump(report, f, ensure_ascii=False, indent=2)
    print_summary(args.tag, report)
    print_compare(args.tag, report)
    print(f"\n报告已写入 {out}   耗时 {report['elapsed_sec']}s")


if __name__ == "__main__":
    main()
