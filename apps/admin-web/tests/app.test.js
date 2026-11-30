import { mount } from '@vue/test-utils'
import { describe, expect, it, vi } from 'vitest'
import ElementPlus from 'element-plus'
import App from '../src/App.vue'

vi.mock('echarts', () => ({
  init: vi.fn(() => ({ setOption: vi.fn(), resize: vi.fn(), dispose: vi.fn() })),
  graphic: { LinearGradient: vi.fn() },
}))

function page() {
  return mount(App, { global: { plugins: [ElementPlus] } })
}

describe('管理端导航（Beta 收敛：热力图已删）', () => {
  it('admin 看到两项菜单（看板 / 审核台），默认展示数据看板', () => {
    const wrapper = page()
    expect(wrapper.findAll('.nav-item')).toHaveLength(2)
    expect(wrapper.text()).toContain('演示身份（非真实鉴权）')
    expect(wrapper.text()).not.toContain('情绪热力图')
    expect(wrapper.find('.stat-card').exists()).toBe(true)
  })

  it('点击审核台切换视图，再点看板可返回', async () => {
    const wrapper = page()
    await wrapper.findAll('.nav-item')[1].trigger('click')
    expect(wrapper.find('.audit-page').exists()).toBe(true)
    await wrapper.findAll('.nav-item')[0].trigger('click')
    expect(wrapper.find('.stat-card').exists()).toBe(true)
  })

  it('降级为 viewer 只剩看板且视图回退', async () => {
    const wrapper = page()
    await wrapper.findAll('.nav-item')[1].trigger('click')
    expect(wrapper.find('.audit-page').exists()).toBe(true)

    wrapper.vm.currentRole = 'viewer'
    await wrapper.vm.$nextTick()
    expect(wrapper.findAll('.nav-item')).toHaveLength(1)
    expect(wrapper.find('.stat-card').exists()).toBe(true)
  })
})
