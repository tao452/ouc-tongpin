import { mount, flushPromises } from "@vue/test-utils";
import { beforeEach, describe, expect, it, vi } from "vitest";
import CrisisPanel from "../src/CrisisPanel.vue";
const row = { id: 7, actorId: 1, source: "STATUS", level: 3, status: "OPEN", occurrences: 2, lastSeenAt: "2026-12-13T10:00:00", bodyExpiresAt: "2026-12-14T10:00:00" };
beforeEach(() => vi.unstubAllGlobals());
function mock({ empty = false, expired = false, denied = false, conflict = false } = {}) {
  vi.stubGlobal("fetch", vi.fn(async (url, options) => {
    const status = denied ? 403 : conflict && options.method === "POST" ? 409 : 200;
    return { status, ok: status === 200, json: async () => ({ message: status === 409 ? "工单已被领取或处理" : "无权访问",
      data: url.includes("?") ? empty ? [] : [row] : { id: 7, bodyExpired: expired, text: expired ? null : "<script>合成文本</script>", audit: [{ adminId: 20, action: "VIEW", note: "", createdAt: "2026-12-13T10:05:00" }] },
    }) };
  }));
}
const panel = () => mount(CrisisPanel, { props: { token: "synthetic-admin" } });
describe("危机预警人工复核", () => {
  it("空态可见且不显示原文", async () => {
    mock({ empty: true }); const wrapper = panel(); await flushPromises();
    expect(wrapper.text()).toContain("暂无预警工单");
    expect(wrapper.find(".crisis-detail").exists()).toBe(false);
  });
  it("管理员显式查看才读取原文，转义文本，提交领取并刷新", async () => {
    mock(); const wrapper = panel(); await flushPromises();
    expect(wrapper.text()).not.toContain("合成文本");
    await wrapper.find("tbody button").trigger("click"); await flushPromises();
    expect(wrapper.find("script").exists()).toBe(false);
    expect(wrapper.text()).toContain("<script>合成文本</script>");
    expect(wrapper.find("form button").element.disabled).toBe(true);
    await wrapper.find("textarea").setValue("开始独立核对合成场景");
    await wrapper.find("form").trigger("submit"); await flushPromises();
    const [, options] = fetch.mock.calls.find(([url]) => url.endsWith("/actions"));
    expect(JSON.parse(options.body)).toEqual({ action: "CLAIM", note: "开始独立核对合成场景" });
    expect(options.headers.Authorization).toBe("Bearer synthetic-admin");
    expect(wrapper.find(".crisis-detail").exists()).toBe(false);
  });
  it("到期原文不显示，冲突保留说明供重试", async () => {
    mock({ expired: true, conflict: true }); const wrapper = panel(); await flushPromises();
    await wrapper.find("tbody button").trigger("click"); await flushPromises();
    expect(wrapper.text()).toContain("原文已到期清理");
    await wrapper.find("textarea").setValue("合成复核说明");
    await wrapper.find("form").trigger("submit"); await flushPromises();
    expect(wrapper.text()).toContain("工单已被领取或处理");
    expect(wrapper.find("textarea").element.value).toBe("合成复核说明");
  });
  it("权限被撤销时退出，显示服务端提示", async () => {
    mock({ denied: true }); const wrapper = panel(); await flushPromises();
    expect(wrapper.emitted("unauthorized")).toHaveLength(1);
    expect(wrapper.text()).toContain("无权访问");
  });
  it("详情读取被拒时即使响应不是 JSON 也会通知退出", async () => {
    mock(); const wrapper = panel(); await flushPromises();
    fetch.mockResolvedValueOnce(new Response("", { status: 403 }));
    await wrapper.get("tbody button").trigger("click"); await flushPromises();
    expect(wrapper.emitted("unauthorized")).toHaveLength(1);
    expect(wrapper.find(".crisis-detail").exists()).toBe(false);
  });
  it("非领取人提交结论被拒时保留管理员会话", async () => {
    mock();
    fetch.mockResolvedValueOnce({ status: 200, ok: true,
      json: async () => ({ data: [{ ...row, status: "IN_REVIEW" }] }) });
    const wrapper = panel(); await flushPromises();
    await wrapper.get("tbody button").trigger("click"); await flushPromises();
    await wrapper.get("textarea").setValue("独立核对");
    fetch.mockResolvedValueOnce({ status: 403, ok: false,
      json: async () => ({ message: "仅领取人可提交复核结论" }) });
    await wrapper.get("form").trigger("submit"); await flushPromises();
    expect(wrapper.emitted("unauthorized")).toBeUndefined();
    expect(wrapper.text()).toContain("仅领取人可提交复核结论");
  });
  it("筛选参数被正确编码，超长说明不能提交", async () => {
    mock(); const wrapper = panel(); await flushPromises();
    await wrapper.findAll("select")[1].setValue("3"); await flushPromises();
    expect(fetch.mock.calls.at(-1)[0]).toContain("level=3");
    await wrapper.find("tbody button").trigger("click"); await flushPromises();
    await wrapper.find("textarea").setValue("字".repeat(501));
    await wrapper.find("form").trigger("submit"); await flushPromises();
    expect(fetch.mock.calls.some(([, options]) => options.method === "POST")).toBe(false);
  });
});
