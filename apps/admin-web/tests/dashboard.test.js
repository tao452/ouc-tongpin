import { mount } from '@vue/test-utils'
import { afterEach, describe, expect, it, vi } from 'vitest'
import ElementPlus from 'element-plus'
import * as echarts from 'echarts'
import DataBoard from '../src/views/DataBoard.vue'

vi.mock('echarts', () => ({
  init: vi.fn(() => ({ setOption: vi.fn(), resize: vi.fn(), dispose: vi.fn() })),
  graphic: { LinearGradient: vi.fn() },
}))

afterEach(() => vi.clearAllMocks())

describe('数据看板组件（真实查库口径，不再写死假数据）', () => {
  it('展示 5 张真实字段卡与一个概览图，无情绪/树洞假指标', () => {
    const wrapper = mount(DataBoard, { global: { plugins: [ElementPlus] } })
    expect(wrapper.findAll('.stat-card')).toHaveLength(5)
    expect(wrapper.text()).toContain('发布需求总数')
    expect(wrapper.text()).toContain('开放中需求')
    expect(wrapper.text()).toContain('已认证用户')
    expect(wrapper.text()).not.toContain('今日打卡次数')
    expect(wrapper.text()).not.toContain('树洞发帖数')
    expect(echarts.init).toHaveBeenCalledTimes(1)
    const overview = echarts.init.mock.results[0].value
    // 图表数据直接来自 stats 卡片，5 项，初始空库为 0
    expect(overview.setOption.mock.calls[0][0].series[0].data).toHaveLength(5)
    expect(overview.setOption.mock.calls[0][0].series[0].data.every(v => v === 0)).toBe(true)
  })

  it('窗口变化时调整图表，离开页面后销毁图表并解除监听', () => {
    const wrapper = mount(DataBoard, { global: { plugins: [ElementPlus] } })
    const chart = echarts.init.mock.results[0].value
    window.dispatchEvent(new Event('resize'))
    expect(chart.resize).toHaveBeenCalledOnce()
    wrapper.unmount()
    expect(chart.dispose).toHaveBeenCalledOnce()
    window.dispatchEvent(new Event('resize'))
    expect(chart.resize).toHaveBeenCalledOnce()
  })
})
