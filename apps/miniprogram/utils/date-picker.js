const pad = (value) => String(value).padStart(2, '0');
const range = (start, end) => Array.from({ length: end - start + 1 }, (_, i) => start + i);

// 根据最早可选日期同步年/月/日列，二月、月末和跨年均钳制到有效日期。
function datePicker(minimum, selected = minimum) {
  const [minYear, minMonth, minDay] = minimum.split('-').map(Number);
  const requested = (selected || minimum).split('-').map(Number);
  const year = Math.max(minYear, Math.min(minYear + 5, requested[0] || minYear));
  const firstMonth = year === minYear ? minMonth : 1;
  const month = Math.max(firstMonth, Math.min(12, requested[1] || firstMonth));
  const firstDay = year === minYear && month === minMonth ? minDay : 1;
  const day = Math.max(
    firstDay,
    Math.min(new Date(year, month, 0).getDate(), requested[2] || firstDay)
  );
  const years = range(minYear, minYear + 5);
  const months = range(firstMonth, 12);
  const days = range(firstDay, new Date(year, month, 0).getDate());
  return {
    years,
    months,
    days,
    value: [years.indexOf(year), months.indexOf(month), days.indexOf(day)],
    date: `${year}-${pad(month)}-${pad(day)}`,
  };
}

function changeDatePicker(current, values, minimum) {
  const columns = [current.years, current.months, current.days];
  const selected = columns.map((column, i) => column[values[i]] ?? column[current.value[i]]);
  return datePicker(minimum, `${selected[0]}-${pad(selected[1])}-${pad(selected[2])}`);
}

module.exports = { datePicker, changeDatePicker };
