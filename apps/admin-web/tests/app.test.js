import { mount, flushPromises } from "@vue/test-utils";
import { describe, expect, it, vi, beforeEach } from "vitest";
import App from "../src/App.vue";
beforeEach(() => {
  localStorage.clear();
  vi.unstubAllGlobals();
});
function responses(status = 200) {
  vi.stubGlobal(
    "fetch",
    vi.fn(async (url) => ({
      ok: status === 200,
      status,
      json: async () =>
        status === 200
          ? {
              data: url.includes("summary")
                ? {
                    reports: 1,
                    disputes: 2,
                    crisis: 0,
                    closed7d: 3,
                  }
                : [
                    {
                      id: 9,
                      title: "自习",
                      content: "一起去图书馆",
                      status: "OPEN",
                      deleted: 0,
                    },
                  ],
            }
          : { message: "无权访问" },
    })),
  );
}
describe("运营后台服务端授权与真实数据", () => {
  it("无令牌时显示登录界面，不展示伪造管理员菜单", () => {
    const wrapper = mount(App);
    expect(wrapper.text()).toContain("管理员访问令牌");
    expect(wrapper.findAll(".nav-item")).toHaveLength(0);
  });
  it("普通用户403不能进入后台", async () => {
    responses(403);
    localStorage.setItem("ouc_ops_token", "synthetic-user-token");
    const wrapper = mount(App);
    await flushPromises();
    expect(wrapper.text()).toContain("无权访问");
    expect(wrapper.findAll(".nav-item")).toHaveLength(0);
    expect(localStorage.getItem("ouc_ops_token")).toBeNull();
  });
  it("刷新遇到无 JSON 的 401 也会清除本地令牌与后台内容", async () => {
    responses();
    localStorage.setItem("ouc_ops_token", "expired-session");
    const wrapper = mount(App);
    await flushPromises();
    vi.stubGlobal("fetch", vi.fn(async () => new Response("", { status: 401 })));
    await wrapper.find(".refresh").trigger("click");
    await flushPromises();
    expect(wrapper.text()).toContain("请重新登录");
    expect(wrapper.find(".ops-app").exists()).toBe(false);
    expect(localStorage.getItem("ouc_ops_token")).toBeNull();
  });
  it("退出后迟到的刷新响应不能恢复上一会话或再次缓存凭据", async () => {
    responses();
    const wrapper = mount(App);
    await wrapper.get("input[type=password]").setValue("first-admin");
    await wrapper.get(".login-card .primary-button").trigger("click");
    await flushPromises();
    const pending = [];
    vi.stubGlobal("fetch", vi.fn(() => new Promise(resolve => pending.push(resolve))));
    await wrapper.get(".refresh").trigger("click");
    expect(pending).toHaveLength(2);
    await wrapper.get(".side-footer button").trigger("click");
    expect(wrapper.get("input[type=password]").element.value).toBe("");
    pending.forEach(resolve => resolve({ ok: true, status: 200, json: async () => ({ data: [] }) }));
    await flushPromises();
    expect(wrapper.find(".ops-app").exists()).toBe(false);
    expect(localStorage.getItem("ouc_ops_token")).toBeNull();
  });
  it("旧请求迟到的 403 不会清掉新登录的管理员", async () => {
    responses();
    localStorage.setItem("ouc_ops_token", "first-admin");
    const wrapper = mount(App);
    await flushPromises();
    let deny;
    fetch.mockReturnValueOnce(new Promise(resolve => { deny = resolve; }));
    await wrapper.get(".refresh").trigger("click");
    await wrapper.get(".side-footer button").trigger("click");
    await wrapper.get("input[type=password]").setValue("next-admin");
    await wrapper.get(".login-card .primary-button").trigger("click");
    await flushPromises();
    deny(new Response("", { status: 403 }));
    await flushPromises();
    expect(wrapper.find(".ops-app").exists()).toBe(true);
    expect(localStorage.getItem("ouc_ops_token")).toBe("next-admin");
  });
  it("处置被拒后重新登录不再显示旧工单及草稿", async () => {
    responses();
    localStorage.setItem("ouc_ops_token", "old-admin");
    const wrapper = mount(App);
    await flushPromises();
    await wrapper.get(".reject").trigger("click");
    await wrapper.get("textarea").setValue("合成处置草稿");
    responses(403);
    await wrapper.get("form").trigger("submit");
    await flushPromises();
    expect(wrapper.text()).toContain("无权访问");
    responses();
    await wrapper.get("input[type=password]").setValue("second-admin");
    await wrapper.get(".login-card .primary-button").trigger("click");
    await flushPromises();
    expect(wrapper.find(".ops-app").exists()).toBe(true);
    expect(wrapper.find(".modal-mask").exists()).toBe(false);
    expect(localStorage.getItem("ouc_ops_token")).toBe("second-admin");
  });
  it("通过授权后只展示争议待办并能切换处置对象", async () => {
    responses();
    localStorage.setItem("ouc_ops_token", "synthetic-admin-token");
    const wrapper = mount(App);
    await flushPromises();
    expect(wrapper.findAll(".nav-item")).toHaveLength(4);
    expect(wrapper.findAll(".stat-link")).toHaveLength(4);
    expect(wrapper.text()).toContain("待处理举报");
    expect(wrapper.text()).toContain("近 7 天已结案");
    expect(wrapper.text()).toContain("一起去图书馆");
    await wrapper.findAll(".nav-item")[1].trigger("click");
    await flushPromises();
    expect(
      fetch.mock.calls.some(([url]) => url.endsWith("/items?type=DISPUTE")),
    ).toBe(true);
    expect(
      fetch.mock.calls.some(([url]) => url.endsWith("/items?type=NEED")),
    ).toBe(false);
    await wrapper.findAll(".stat-link")[2].trigger("click");
    expect(wrapper.text()).toContain("危机预警");
  });
  it("处置必须填写原因，携带服务端令牌并刷新列表", async () => {
    responses();
    localStorage.setItem("ouc_ops_token", "synthetic-admin-token");
    const wrapper = mount(App);
    await flushPromises();
    await wrapper.find(".reject").trigger("click");
    await wrapper.find("textarea").setValue("合成审核依据");
    await wrapper.find("form").trigger("submit");
    await flushPromises();
    const call = fetch.mock.calls.find(([url]) => url.endsWith("/actions"));
    expect(JSON.parse(call[1].body)).toEqual({
      type: "REPORT",
      id: 9,
      action: "DISMISS",
      reason: "合成审核依据",
    });
    expect(call[1].headers.Authorization).toBe("Bearer synthetic-admin-token");
  });
  it("预警入口权限失效时清除令牌并给出重新登录提示", async () => {
    responses();
    localStorage.setItem("ouc_ops_token", "synthetic-admin-token");
    const wrapper = mount(App);
    await flushPromises();
    responses(403);
    await wrapper.findAll(".nav-item").at(2).trigger("click");
    await flushPromises();
    expect(wrapper.text()).toContain("登录已失效或无管理员权限，请重新登录");
    expect(localStorage.getItem("ouc_ops_token")).toBeNull();
    expect(wrapper.findAll(".nav-item")).toHaveLength(0);
  });
});
