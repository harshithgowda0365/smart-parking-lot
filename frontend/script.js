// Shared script for availability.html and bookings.html.
// All buttons call the Java backend (ParkingServer) via fetch():
//   GET  /api/state, POST /api/park (type, number, slotId, durationHours), POST /api/exit (number)

const messageEl = document.getElementById("message");
const slotGridEl = document.getElementById("slotGrid");
const selectedVehicleArtEl = document.getElementById("selectedVehicleArt");
const bookFormEl = document.getElementById("bookForm");
const durationPickerEl = document.getElementById("durationPicker");
const customHoursEl = document.getElementById("customHours");
const ongoingBodyEl = document.getElementById("ongoingBody");
const previousBodyEl = document.getElementById("previousBody");
const receiptEl = document.getElementById("receipt");

let slotsData = [];
let logsData = [];
let selectedType = null;
let selectedSlot = null;
let selectedHours = 1;      // booked duration in whole hours (default 1)
let selectedHourlyRate = 10; // rate of the selected slot's vehicle type
let customMode = false;      // true when "More hours" is selected

const TYPE_RANGES = { Bike: "B1-B5", Car: "C1-C5", Truck: "T1-T5" };
const TYPE_RATES = { Bike: 10, Car: 20, Truck: 40 };

function parkingRequest(path, options = {}) {
  let token = localStorage.getItem("parkingBookingToken");
  if (!token) {
    token = crypto.randomUUID();
    localStorage.setItem("parkingBookingToken", token);
  }
  const headers = new Headers(options.headers);
  headers.set("X-Booking-Token", token);
  return fetch(path, { ...options, headers });
}

function showMessage(text, isError) {
  if (!messageEl) return;
  messageEl.textContent = text;
  messageEl.className = "message " + (isError ? "error" : "success");
}

// GET /api/state -> refresh whichever screen is showing
async function loadState() {
  try {
    const res = await parkingRequest("/api/state");
    const data = await res.json();
    if (!res.ok) throw new Error(data.error);
    slotsData = data.slots;
    logsData = data.logs;
    renderAvailability();
    renderBookings();
  } catch (err) {
    showMessage("Could not load parking availability. Try again in a moment.", true);
  }
}

/* ---------- Duration picker (Confirm Booking panel) ---------- */

// Refresh preset prices, active button and the estimated total.
// Every preset button selects the TOTAL duration (e.g. +1 hr then +2 hrs = 2 hours).
function updateDurationUI() {
  if (!durationPickerEl) return;
  document.querySelectorAll(".duration-price").forEach(function (span) {
    const h = parseInt(span.getAttribute("data-price-hours"), 10);
    span.textContent = "₹" + (h * selectedHourlyRate);
  });
  document.querySelectorAll(".duration-btn").forEach(function (btn) {
    if (btn.id === "moreHoursBtn") {
      btn.classList.toggle("active", customMode);
    } else {
      btn.classList.toggle("active", !customMode && selectedHours === parseInt(btn.getAttribute("data-hours"), 10));
    }
  });
  document.getElementById("customDurationRow").classList.toggle("hidden", !customMode);
  const estEl = document.getElementById("estimatedTotalText");
  if (selectedHours && selectedHours > 0) {
    estEl.textContent = "Estimated total: ₹" + (selectedHours * selectedHourlyRate);
  } else {
    estEl.textContent = "Estimated total: enter a positive whole number of hours";
  }
}

function resetDuration(rate, showPicker) {
  selectedHourlyRate = rate;
  selectedHours = 1;
  customMode = false;
  if (customHoursEl) customHoursEl.value = "";
  if (durationPickerEl) durationPickerEl.classList.toggle("hidden", !showPicker);
  updateDurationUI();
}

if (durationPickerEl) {
  document.querySelectorAll(".duration-btn[data-hours]").forEach(function (btn) {
    btn.addEventListener("click", function () {
      customMode = false;
      selectedHours = parseInt(btn.getAttribute("data-hours"), 10);
      if (customHoursEl) customHoursEl.value = "";
      updateDurationUI();
    });
  });
  document.getElementById("moreHoursBtn").addEventListener("click", function () {
    customMode = true;
    const raw = customHoursEl ? customHoursEl.value.trim() : "";
    selectedHours = (/^\d+$/.test(raw) && parseInt(raw, 10) > 0) ? parseInt(raw, 10) : null;
    updateDurationUI();
    if (customHoursEl) customHoursEl.focus();
  });
  customHoursEl.addEventListener("input", function () {
    const raw = customHoursEl.value.trim();
    selectedHours = (/^\d+$/.test(raw) && parseInt(raw, 10) > 0) ? parseInt(raw, 10) : null;
    updateDurationUI(); // estimated total updates as soon as the duration changes
  });
}

/* ---------- Check Slot Availability screen ---------- */

// Vehicle artwork cropped from home-vehicles.png (the banner image):
// Bike = motorcycle on the left, Car = green car in the middle, Truck = delivery truck on the right.
const VEHICLE_ART = {
  Bike: "vehicles/bike.png",
  Car: "vehicles/car.png",
  Truck: "vehicles/truck.png"
};

function vehicleImg(type, className) {
  const img = document.createElement("img");
  img.className = className;
  img.src = VEHICLE_ART[type];
  img.alt = "";
  return img;
}

function renderAvailability() {
  if (!slotGridEl || !selectedType) return;
  slotGridEl.innerHTML = "";
  slotGridEl.classList.remove("hidden");

  // Large cropped artwork of the selected vehicle above the bays
  if (selectedVehicleArtEl) {
    selectedVehicleArtEl.innerHTML = "";
    selectedVehicleArtEl.appendChild(vehicleImg(selectedType, "preview-vehicle-img"));
    selectedVehicleArtEl.classList.remove("hidden");
  }

  // Show only the five bays of the selected type, as real clickable buttons
  slotsData.filter(function (s) { return s.vehicleType === selectedType; })
    .forEach(function (s) {
      const isSelected = selectedSlot === s.slotId;
      const btn = document.createElement("button");
      btn.type = "button";
      btn.className = "bay" + (s.occupied ? " occupied" : " available") + (isSelected ? " selected" : "");
      btn.disabled = s.occupied;
      btn.setAttribute("aria-label", s.slotId + " - " + (s.occupied ? "Occupied" : "Available") + ", ₹" + s.hourlyRate + " per hour");

      const check = document.createElement("span");
      check.className = "bay-check";
      check.textContent = "✓";
      btn.appendChild(check);

      const bayId = document.createElement("span");
      bayId.className = "bay-id";
      bayId.textContent = s.slotId;
      btn.appendChild(bayId);

      const vehicle = document.createElement("span");
      vehicle.className = "bay-vehicle";
      vehicle.appendChild(vehicleImg(s.vehicleType, "bay-vehicle-img"));
      btn.appendChild(vehicle);

      const badge = document.createElement("span");
      badge.className = "badge" + (s.occupied ? " occupied" : "");
      badge.textContent = s.occupied ? "Occupied" : "Available";
      btn.appendChild(badge);

      const rate = document.createElement("span");
      rate.className = "bay-rate";
      rate.textContent = "₹" + s.hourlyRate + "/hr";
      btn.appendChild(rate);

      if (s.occupied && s.vehicleNumber) {
        const num = document.createElement("span");
        num.className = "bay-vehicle-no";
        num.textContent = s.vehicleNumber;
        btn.appendChild(num);
      }

      if (!s.occupied) {
        btn.addEventListener("click", function () {
          selectedSlot = s.slotId;
          document.getElementById("selectedSlotText").textContent =
            "Selected bay: " + s.slotId + " (" + s.vehicleType + ")";
          document.getElementById("selectedRateText").textContent =
            "Hourly rate: ₹" + s.hourlyRate + "/hour";
          document.getElementById("confirmBtn").disabled = false;
          resetDuration(s.hourlyRate, true); // show picker below slot ID, default 1 hour
          renderAvailability(); // redraw to highlight the selected bay
        });
      }
      slotGridEl.appendChild(btn);
    });
}

if (slotGridEl) {
  document.querySelectorAll(".type-btn").forEach(function (btn) {
    btn.addEventListener("click", function () {
      selectedType = btn.getAttribute("data-type");
      selectedSlot = null;
      document.querySelectorAll(".type-btn").forEach(function (b) {
        b.classList.toggle("active", b === btn);
      });
      document.getElementById("typeHint").textContent =
        selectedType + " slots: " + TYPE_RANGES[selectedType] + " - select an available slot.";
      document.getElementById("selectedSlotText").textContent = "Selected bay: none";
      document.getElementById("selectedRateText").textContent =
        "Hourly rate: ₹" + (TYPE_RATES[selectedType] || 10) + "/hour";
      document.getElementById("confirmBtn").disabled = true;
      resetDuration(TYPE_RATES[selectedType] || 10, true); // picker visible in the panel as soon as a type is chosen
      bookFormEl.classList.remove("hidden");
      renderAvailability();
    });
  });
}

if (bookFormEl) {
  // Booking happens ONLY when Confirm Booking is clicked.
  // The form's submit (e.g. pressing Enter in the registration box) is blocked,
  // so nothing is ever auto-booked by selecting a slot/type or pressing Enter.
  bookFormEl.addEventListener("submit", function (e) { e.preventDefault(); });

  document.getElementById("confirmBtn").addEventListener("click", async function () {
    const number = document.getElementById("parkNumber").value.trim();
    if (!selectedSlot) { showMessage("Please select an available slot first.", true); return; }
    if (!number) { showMessage("Please enter a registration number.", true); return; }
    if (!selectedHours || !Number.isInteger(selectedHours) || selectedHours <= 0) {
      showMessage("Duration must be a positive whole number of hours.", true); return;
    }

    try {
      // Book the exact slot selected; the backend re-checks it is still free,
      // validates the duration and recalculates the estimated total itself
      const res = await parkingRequest("/api/park", {
        method: "POST",
        headers: { "Content-Type": "application/x-www-form-urlencoded" },
        body: new URLSearchParams({
          type: selectedType, number: number, slotId: selectedSlot, durationHours: selectedHours
        })
      });
      const data = await res.json();
      if (data.success) {
        sessionStorage.setItem("bookingMessage",
          "Booking confirmed! " + data.vehicleType + " " + data.vehicleNumber +
          " booked in slot " + data.slotId + " at " + data.entryTime +
          " for " + data.bookedHours + " hour(s). Estimated total: ₹" + data.estimatedTotal + ".");
        window.location.href = "bookings.html"; // opens Your Bookings -> Ongoing Sessions
        return;
      }
      // e.g. slot was just taken: show the message and refresh availability
      showMessage(data.error, true);
      selectedSlot = null;
      document.getElementById("selectedSlotText").textContent = "Selected bay: none";
      document.getElementById("selectedRateText").textContent = "Hourly rate: ₹" + selectedHourlyRate + "/hour";
      document.getElementById("confirmBtn").disabled = true;
      resetDuration(selectedHourlyRate, true);
      await loadState();
    } catch (err) {
      showMessage("Could not connect to the Java server.", true);
    }
  });
}

/* ---------- Your Bookings screen ---------- */

function showTab(name) {
  const ongoing = name === "ongoing";
  document.getElementById("tabOngoing").classList.toggle("active", ongoing);
  document.getElementById("tabPrevious").classList.toggle("active", !ongoing);
  document.getElementById("panelOngoing").classList.toggle("hidden", !ongoing);
  document.getElementById("panelPrevious").classList.toggle("hidden", ongoing);
}

if (ongoingBodyEl) {
  document.getElementById("tabOngoing").addEventListener("click", function () { showTab("ongoing"); });
  document.getElementById("tabPrevious").addEventListener("click", function () { showTab("previous"); });
}

function renderBookings() {
  if (!ongoingBodyEl) return;
  const ongoing = logsData.filter(function (log) { return log.exitTime === null; });
  const previous = logsData.filter(function (log) { return log.exitTime !== null; });

  // Ongoing Sessions: active bookings with booked duration + estimated total, each with a Check Out button
  ongoingBodyEl.innerHTML = "";
  if (!ongoing.length) {
    ongoingBodyEl.innerHTML = '<tr><td colspan="7">No ongoing sessions.</td></tr>';
  }
  ongoing.forEach(function (log) {
    const tr = document.createElement("tr");
    const bookedHours = log.bookedHours || 1;
    const estimated = (log.estimatedTotal !== null && log.estimatedTotal !== undefined)
      ? log.estimatedTotal : bookedHours * (log.hourlyRate || 0);
    const cells = [
      log.vehicleNumber, log.vehicleType, log.slotId, log.entryTime,
      bookedHours + " hour(s)", "₹" + estimated
    ];
    cells.forEach(function (value) {
      const td = document.createElement("td");
      td.textContent = value;
      tr.appendChild(td);
    });
    const actionTd = document.createElement("td");
    const btn = document.createElement("button");
    btn.type = "button";
    btn.className = "checkout-btn";
    btn.textContent = "Check Out";
    btn.addEventListener("click", function () { checkout(log.vehicleNumber); });
    actionTd.appendChild(btn);
    tr.appendChild(actionTd);
    ongoingBodyEl.appendChild(tr);
  });

  // Previous Bookings: checked-out bookings with duration and final fee
  previousBodyEl.innerHTML = "";
  if (!previous.length) {
    previousBodyEl.innerHTML = '<tr><td colspan="7">No previous bookings.</td></tr>';
  }
  previous.slice().reverse().forEach(function (log) {
    const tr = document.createElement("tr");
    const cells = [
      log.vehicleNumber, log.vehicleType, log.slotId, log.entryTime, log.exitTime,
      log.durationText || "-", "₹" + log.fee
    ];
    cells.forEach(function (value) {
      const td = document.createElement("td");
      td.textContent = value;
      tr.appendChild(td);
    });
    previousBodyEl.appendChild(tr);
  });
}

function showReceipt(data) {
  const currency = new Intl.NumberFormat("en-IN", { style: "currency", currency: "INR" });
  const fields = [
    ["Vehicle number", data.vehicleNumber], ["Vehicle category", data.vehicleType],
    ["Parking slot", data.slotId], ["Entry time (IST)", data.entryTime],
    ["Exit time (IST)", data.exitTime], ["Duration", data.durationText],
    ["Billable hours", data.parkedHours], ["Rate", currency.format(data.hourlyRate) + "/hour"],
    ["Total fee", currency.format(data.fee)]
  ];
  const details = document.getElementById("receipt-details");
  details.replaceChildren();
  for (const [label, value] of fields) {
    const row = document.createElement("div");
    const term = document.createElement("dt");
    const detail = document.createElement("dd");
    term.textContent = label;
    detail.textContent = value;
    row.append(term, detail);
    details.append(row);
  }
  receiptEl.showModal();
}

document.getElementById("print-receipt")?.addEventListener("click", () => window.print());

// POST /api/exit -> fee is calculated on the server, slot is freed there,
// and on the next loadState() the booking appears under Previous Bookings
async function checkout(number) {
  try {
    const res = await parkingRequest("/api/exit", {
      method: "POST",
      headers: { "Content-Type": "application/x-www-form-urlencoded" },
      body: new URLSearchParams({ number: number })
    });
    const data = await res.json();
    if (data.success) {
      showReceipt(data);
      showMessage("Checked out: " + data.vehicleNumber + " (slot " + data.slotId + "), fee ₹" + data.fee + ".", false);
      await loadState();
      showTab("previous"); // the booking has moved to Previous Bookings
    } else {
      showMessage(data.error, true);
      await loadState();
    }
  } catch (err) {
    showMessage("Could not connect to the Java server.", true);
  }
}

/* ---------- Init ---------- */

// Show the confirmation message after being redirected from Availability
if (messageEl && sessionStorage.getItem("bookingMessage")) {
  showMessage(sessionStorage.getItem("bookingMessage"), false);
  sessionStorage.removeItem("bookingMessage");
}
loadState();
