const { test } = require('node:test');
const assert = require('node:assert/strict');
const { datePicker, changeDatePicker } = require('../utils/date-picker');

test('日期选择器不出现过去日期，旧日期自动回到今天', () => {
  const picker = datePicker('2026-12-01', '2024-01-01');
  assert.equal(picker.date, '2026-12-01');
  assert.deepEqual(picker.months, [12]);
  assert.equal(picker.years[0], 2026);
});

test('从月末滚到二月保留有效日期，区分闰年', () => {
  const ordinary = datePicker('2026-01-01', '2026-01-31');
  assert.equal(changeDatePicker(ordinary, [0, 1, 30], '2026-01-01').date, '2026-02-28');
  assert.equal(datePicker('2028-01-01', '2028-02-31').date, '2028-02-29');
});

test('跨年后可选一月，返回当年恢复最早日期限制', () => {
  const yearEnd = datePicker('2026-12-31');
  const next = changeDatePicker(yearEnd, [1, 0, 0], '2026-12-31');
  assert.equal(next.date, '2027-12-31');
  assert.equal(next.months[0], 1);
  const january = changeDatePicker(next, [1, 0, 30], '2026-12-31');
  assert.equal(january.date, '2027-01-31');
  assert.equal(changeDatePicker(january, [0, 0, 30], '2026-12-31').date, '2026-12-31');
});
