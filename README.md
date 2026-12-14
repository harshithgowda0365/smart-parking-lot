# Smart Parking Lot

The browser app lives in `frontend/`. The Java HTTP API and Dockerfile
live in `backend/`. PostgreSQL stores active and completed bookings.

## Deploy

1. Create a Supabase project. Run `supabase/schema.sql` in **SQL Editor**.
   Under **Connect**, open the **Session pooler** connection details.
2. Create a Render Web Service from this repository, or update the
   existing service. Select **Docker**, set **Root Directory** to
   `backend`, and set **Health Check Path** to `/health`.
   Add these environment variables in Render:
   - `JDBC_DATABASE_URL`: `jdbc:postgresql://<pooler-host>:5432/postgres?sslmode=require`
   - `DATABASE_USER`: the session pooler username, typically `postgres.<project-ref>`
   - `DATABASE_PASSWORD`: the Supabase database password.
   Render sets `PORT`. Deploy and verify that the Render URL ending in
   `/health` returns `OK`.
3. Import the same GitHub repository in Vercel. Set **Root Directory** to
   `frontend`, choose the **Other** framework preset, and use the default
   build and output settings. Add `BACKEND_URL` with the HTTPS Render service
   URL, then deploy. The Vercel server-side function forwards same-origin
   API calls to Render. Database credentials belong only in Render.
4. On the Vercel URL, book a test slot, reload the page, and check out.
   Confirm that the slot is free and the record appears in Previous Bookings.
   In a second browser, verify that the shared slot appears occupied during
   the booking and that the registration is visible only in the original browser.

Bookings are tied to a random token in the browser's local storage.
Clearing site data or switching browsers removes access to that browser's
bookings. The availability grid is shared. Earlier in-memory sessions
aren't migrated by this setup.

## Revenue forecast

Open **Your Bookings → Parking revenue forecast**. The forecast learns from
the checkout fees stored in PostgreSQL. It groups fees by India calendar date,
includes zero-revenue days after the first recorded day, and fits a mean
daily revenue for each weekday using up to 90 completed days. Once at least
28 days of history are available, it shows estimates for the next seven
calendar days. It reports the mean absolute error on the last seven
completed days, using a separate fit that excludes those days.

Predictions estimate gross parking fees, before expenses. The forecast is
public and contains aggregate totals. The app displays an insufficient-history
message until enough data is collected.
