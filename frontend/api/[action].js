const methods = { state: "GET", park: "POST", exit: "POST", forecast: "GET", dashboard: "GET" };

export default async function handler(req, res) {
  res.setHeader("Cache-Control", "no-store");
  const { action } = req.query;
  if (!Object.hasOwn(methods, action) || Array.isArray(action)) {
    return res.status(404).json({ error: "Not found." });
  }
  if (req.method !== methods[action]) {
    return res.status(405).json({ error: "Method not allowed." });
  }
  const backend = process.env.BACKEND_URL;
  if (!backend) return res.status(503).json({ error: "Backend URL is missing." });
  const headers = { "X-Booking-Token": req.headers["x-booking-token"] || "" };
  const options = { method: req.method, headers, signal: AbortSignal.timeout(60000) };
  if (req.method === "POST") {
    headers["Content-Type"] = "application/x-www-form-urlencoded";
    options.body = typeof req.body === "string" ? req.body : new URLSearchParams(req.body).toString();
  }
  try {
    const upstream = await fetch(new URL("/api/" + action, backend), options);
    res.status(upstream.status).send(await upstream.json());
  } catch {
    res.status(502).json({ error: "Parking server is temporarily unavailable." });
  }
}
