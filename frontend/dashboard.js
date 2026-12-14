const find = id => document.getElementById(id);
const money = new Intl.NumberFormat("en-IN", { style: "currency", currency: "INR", maximumFractionDigits: 0 });
const status = find("dashboard-status");
let updated = false;

function renderDashboard(data) {
  const total = data.categories.reduce((sum, category) => sum + category.total, 0);
  const occupied = data.categories.reduce((sum, category) => sum + category.occupied, 0);
  const percent = total ? Math.round(100 * occupied / total) : 0;
  find("dashboard-percent").textContent = percent + "%";
  find("occupancy-ring").style.setProperty("--occupied", percent + "%");
  find("dashboard-revenue").textContent = money.format(data.revenue);

  const counts = find("dashboard-counts");
  counts.replaceChildren();
  for (const [label, value] of [["Occupied", occupied], ["Available", total - occupied], ["Total capacity", total]]) {
    const term = document.createElement("dt");
    term.textContent = label;
    const number = document.createElement("dd");
    number.textContent = value;
    counts.append(term, number);
  }

  const bars = find("dashboard-categories");
  bars.replaceChildren();
  for (const { type, occupied, total } of data.categories) {
    const row = document.createElement("div");
    row.className = "category-row";
    const label = document.createElement("span");
    label.textContent = type;
    const bar = document.createElement("progress");
    bar.max = total;
    bar.value = occupied;
    bar.setAttribute("aria-label", type + " occupancy");
    const count = document.createElement("span");
    count.textContent = occupied + "/" + total;
    row.append(label, bar, count);
    bars.append(row);
  }

  const activity = find("dashboard-activity");
  activity.replaceChildren();
  for (const event of data.activity) {
    const row = activity.insertRow();
    for (const value of [event.type, event.slot, event.event, event.time, event.fee === null ? "—" : money.format(event.fee)]) {
      row.insertCell().textContent = value;
    }
  }
  if (!data.activity.length) {
    const cell = activity.insertRow().insertCell();
    cell.colSpan = 5;
    cell.textContent = "No parking activity yet.";
  }
}

async function refresh() {
  try {
    const response = await fetch("/api/dashboard", { cache: "no-store" });
    if (!response.ok) throw new Error("Dashboard unavailable");
    renderDashboard(await response.json());
    if (status.textContent !== "Live status") status.textContent = "Live status";
    status.dataset.live = "true";
    updated = true;
  } catch {
    status.textContent = updated ? "Updates paused · showing last known status" : "Live status temporarily unavailable";
    status.dataset.live = "false";
    if (!updated) find("dashboard-activity").rows[0].cells[0].textContent = "Activity unavailable.";
  } finally {
    setTimeout(refresh, 15000);
  }
}

refresh();
