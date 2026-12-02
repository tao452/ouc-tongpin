const { api, screen, timestamp } = require('../../utils/companion');
screen({
  data: { summary: null, events: [], error: '' },
  async onShow() {
    const r = await api('/api/companion/credit');
    this.setData({
      summary: r.summary,
      events: r.events.map((x) => ({
        ...x,
        title:
          { ATTENDANCE: '双方确认到场', REVIEW: '收到匿名互评', NO_SHOW: '履约纠纷核实' }[x.kind] ||
          x.kind,
        time: timestamp(x.createdAt),
      })),
    });
  },
});
