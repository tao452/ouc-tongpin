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
                    needs: 3,
                    applications: 2,
                    matches: 1,
                    reports: 0,
                    attended: 1,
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
  });
  it("通过授权后展示真实统计并能切换审核对象", async () => {
    responses();
    localStorage.setItem("ouc_ops_token", "synthetic-admin-token");
    const wrapper = mount(App);
    await flushPromises();
    expect(wrapper.findAll(".nav-item")).toHaveLength(8);
    expect(wrapper.text()).toContain("一起去图书馆");
    await wrapper.findAll(".nav-item")[1].trigger("click");
    await flushPromises();
    expect(
      fetch.mock.calls.some(([url]) => url.endsWith("/items?type=APPLICATION")),
    ).toBe(true);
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
      type: "NEED",
      id: 9,
      action: "HIDE",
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
    await wrapper.findAll(".nav-item").at(-1).trigger("click");
    await flushPromises();
    expect(wrapper.text()).toContain("登录已失效或无管理员权限，请重新登录");
    expect(localStorage.getItem("ouc_ops_token")).toBeNull();
    expect(wrapper.findAll(".nav-item")).toHaveLength(0);
  });
});
