export function bytes(n) {
  const v = Number(n) || 0;
  if (v < 1024) return v + " B";
  const units = ["KB", "MB", "GB", "TB"];
  let i = -1;
  let x = v;
  do { x /= 1024; i += 1; } while (x >= 1024 && i < units.length - 1);
  return x.toFixed(x >= 100 || i === 0 ? 0 : 1) + " " + units[i];
}

export function speed(n) {
  return (Number(n) || 0) > 0 ? bytes(n) + "/s" : "-";
}

export function eta(seconds) {
  const s = Number(seconds);
  if (!isFinite(s) || s < 0) return "-";
  if (s < 60) return Math.round(s) + "s";
  if (s < 3600) return Math.floor(s / 60) + "m" + (Math.round(s % 60) + "s");
  return Math.floor(s / 3600) + "h" + Math.floor((s % 3600) / 60) + "m";
}

export function time(ts) {
  if (!ts) return "-";
  const d = new Date(Number(ts));
  const p = (n) => String(n).padStart(2, "0");
  return d.getFullYear() + "-" + p(d.getMonth() + 1) + "-" + p(d.getDate()) +
    " " + p(d.getHours()) + ":" + p(d.getMinutes());
}