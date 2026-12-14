const status = document.getElementById("forecast-status");
const currency = new Intl.NumberFormat("en-IN", { style: "currency", currency: "INR" });

try {
  const response = await fetch("/api/forecast");
  if (!response.ok) throw new Error("Forecast unavailable");
  const forecast = await response.json();
  if (forecast.status === "insufficient_data") {
    status.textContent = `Forecast needs ${forecast.requiredDays} days of history. Available so far: ${forecast.historyDays}.`;
  } else {
    status.textContent = `Trained on ${forecast.historyDays} days of checkout history. Average daily error on the last 7 completed days: ${currency.format(forecast.holdoutMAE)}.`;
    const rows = document.getElementById("forecast-rows");
    for (const day of forecast.days) {
      const row = rows.insertRow();
      row.insertCell().textContent = day.date;
      row.insertCell().textContent = currency.format(day.revenue);
    }
    document.getElementById("forecast-table").hidden = false;
  }
} catch {
  status.textContent = "The revenue forecast is temporarily unavailable.";
}
