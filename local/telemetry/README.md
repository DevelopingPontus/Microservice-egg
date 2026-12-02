# Local Fatigue Telemetry (`local/telemetry`)

## What happens on computer, stays on computer

- **An observability tool** that runs in the background on your machine. It reads how you do things on it to generate readings about your current estimated fatigue, sleepiness, distraction and stress.
- **Respects you** by never reading **what** you do or how **much** you do. Values are only shown as comparisons of your best you against your current you.
- **Quiet during your first 7 days** — learns your normal values before firing any fatigue alerts.

---

## What You Need

- **[uv](https://docs.astral.sh/uv/)** (installs Python 3.12 and all packages automatically):
  ```bash
  brew install uv   # macOS
  # or: curl -LsSf https://astral.sh/uv/install.sh | sh
  ```
- **Docker** *(Recommended)* — for the live visual dashboards (Grafana & Prometheus).
- **OS Permissions**:
  - **macOS**: Allow your terminal app under **Accessibility** and **Input Monitoring** (plus **Camera** if you opt into webcam check-ins). Option **6** in `./start.sh` opens these settings for you.
  - **Linux (X11)**: `xdotool` so the tracker can tell when you switch apps.

---

## Setup

```bash
cd local/telemetry

# Standard setup (typing, mouse, app focus + tests)
uv sync --extra dev

# Standard setup + optional webcam check-ins
uv sync --extra dev --extra webcam
```

---

## How to Run It

### Guided Menu (Recommended)

```bash
./start.sh
```

The interactive menu lets you:
1. **Start Full Stack** — Runs background typing, mouse, and app-focus tracking together with the live Grafana & Prometheus dashboards.
2. **Start Full Stack + Webcam** — Same as above, plus brief 60-second camera check-ins (at most once every 10 minutes) only when your typing/mouse rhythm looks tired or you're silently reading.
3. **Start Local Collector Only** — Runs just the lightweight background tracker without Docker or dashboards.
4. **Setup / Install Dependencies** — Installs or updates what's needed (with or without optional webcam support).
5. **Enable Auto-Start on Login** — Starts the lightweight tracker automatically when you log in so your personal baseline stays continuous.
6. **Fix macOS Permissions** — Opens the exact macOS Privacy settings panes (Accessibility, Input Monitoring, Camera) and explains why each is needed.
7. **Revert / Reset Settings** — Cleanly undo everything: disable auto-start, reset your personal baselines, or open Privacy settings to revoke permissions.
8. **Run Tests** — Runs the automated test suite to verify everything works.
9. **Quit** — Exits the menu.

### Direct Commands

```bash
# Run just the background tracker (no Docker)
uv run python run.py

# Run with optional 60-second webcam check-ins
uv run python run.py --enable-webcam

# Start the live dashboards manually
docker compose up -d
```

---

## Dashboards & Local Storage

- **Grafana Dashboards**: `http://127.0.0.1:3000` (*Local Fatigue Telemetry* & *DevOps & System Health*)
- **Prometheus**: `http://127.0.0.1:9090` (keeps 65 days of chart history and runs the fatigue alerts)
- **Live Metrics Feed**: `http://127.0.0.1:9105/metrics`
- **Local Database**: `data/telemetry.db` (owner-only file; raw timing data auto-deletes after 14 days while keeping your personal baselines)

---

## Learn More

- **[Process Docs](../../docs/telemetry/index.html)** — See how this was built: plain-English evolution stories, live dashboard views, and design decisions.
- **[METRICS.md](../../docs/telemetry/assets/METRICS.md)** — Science behind each metric, quality filters, and alert thresholds.
- **[FLOWCHART.md](../../docs/telemetry/assets/FLOWCHART.md)** — Auto-generated architecture diagrams (refresh anytime with `uv run python generate_flowchart.py`).

## Developer Checks

```bash
uv run ruff check app tests run.py cli.py
uv run pytest -v --cov=app
```
