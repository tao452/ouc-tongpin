const { canInteract, api, screen } = require('../../../utils/companion');
const { datePicker, changeDatePicker } = require('../../../utils/date-picker');
screen({
  data: {
    scenes: ['运动', '学习', '美食', '娱乐', '其他'],
    icons: ['🏀', '📖', '🍜', '🎬', '🌿', '✦'],
    scene: '',
    date: '',
    time: '',
    remark: '',
    address: '',
    lat: null,
    lng: null,
    locationPicked: false,
    saving: false,
    error: '',
    picker: '',
    datePicker: null,
    timePicker: [18, 0],
    hours: Array.from({ length: 24 }, (_, i) => String(i).padStart(2, '0')),
    minutes: Array.from({ length: 60 }, (_, i) => String(i).padStart(2, '0')),
  },
  onLoad() {
    const d = new Date();
    this.setData({
      today:
        d.getFullYear() +
        '-' +
        String(d.getMonth() + 1).padStart(2, '0') +
        '-' +
        String(d.getDate()).padStart(2, '0'),
    });
  },
  select(e) {
    this.setData({ scene: e.currentTarget.dataset.scene });
  },
  input(e) {
    const field = e.currentTarget.dataset.field;
    const patch = { [field]: e.detail.value };
    // 手改地址后原坐标不再对应，必须清掉，避免"地址写 A、坐标在 B"。
    if (field === 'address') {
      patch.lat = null;
      patch.lng = null;
      patch.locationPicked = false;
    }
    this.setData(patch);
  },
  chooseLocation() {
    wx.chooseLocation({
      success: (res) => {
        this.setData({
          address: res.address || res.name || '',
          lat: res.latitude,
          lng: res.longitude,
          locationPicked: true,
          error: '',
        });
      },
      fail: (err) => {
        const msg = (err && err.errMsg) || '';
        if (msg.includes('cancel')) return;
        wx.showToast({ title: '地图选点失败，可手动填写地点', icon: 'none' });
      },
    });
  },
  clearLocation() {
    this.setData({ address: '', lat: null, lng: null, locationPicked: false });
  },
  openDate() {
    this.onLoad();
    this.setData({ picker: 'date', datePicker: datePicker(this.data.today, this.data.date) });
  },
  changeDate(e) {
    this.setData({
      datePicker: changeDatePicker(this.data.datePicker, e.detail.value, this.data.today),
    });
  },
  openTime() {
    this.setData({
      picker: 'time',
      timePicker: (this.data.time || '18:00').split(':').map(Number),
    });
  },
  changeTime(e) {
    this.setData({ timePicker: e.detail.value });
  },
  cancelPicker() {
    this.setData({ picker: '' });
  },
  confirmPicker() {
    if (this.data.picker === 'date') this.setData({ date: this.data.datePicker.date });
    if (this.data.picker === 'time')
      this.setData({ time: this.data.timePicker.map((v) => String(v).padStart(2, '0')).join(':') });
    this.cancelPicker();
  },
  stopPropagation() {},
  async submit() {
    if (!canInteract('发布需求')) return;
    if (this.data.saving) return;
    const { scene, date, time, remark, address, lat, lng } = this.data;
    if (!scene || !date || !time || !remark.trim())
      throw new Error('请填写活动类型、时间和一句话描述');
    const when = new Date(date + 'T' + time + ':00+08:00');
    if (when.getTime() <= Date.now()) throw new Error('请选择未来的活动时间');
    this.setData({ saving: true, error: '' });
    try {
      await api('/api/match/needs', 'POST', {
        scene,
        time: when.toISOString(),
        location: {
          address: address.trim() || '地点待商议',
          lat: Number.isFinite(lat) ? lat : null,
          lng: Number.isFinite(lng) ? lng : null,
        },
        skillTags: [],
        remark: remark.trim(),
      });
      this.setData({
        scene: '', date: '', time: '', remark: '',
        address: '', lat: null, lng: null, locationPicked: false,
      });
      wx.showToast({ title: '需求已发布', icon: 'success' });
      wx.switchTab({ url: '/pages/plaza/index' });
    } finally {
      this.setData({ saving: false });
    }
  },
});
