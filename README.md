# EGG (`Microservice-egg`) — *"Don't crack under pressure"*

[![CI — Local Telemetry](https://github.com/DevelopingPontus/Microservice-egg/actions/workflows/ci-local-telemetry.yml/badge.svg)](https://github.com/DevelopingPontus/Microservice-egg/actions/workflows/ci-local-telemetry.yml)
[![Process Docs](https://img.shields.io/badge/Process%20Docs-GitHub%20Pages-38bdf8)](https://developingpontus.github.io/Microservice-egg/)

---

## 1. Product Brief & Neuropsychological Foundation (The "Why")

Standard productivity tools often fail users with ADHD because manual planning and timer logging add mental friction when executive function is already taxed. Grounded in Dr. Russell A. Barkley's **4 Prefrontal Cortex Executive Circuits** (*What, When, Why, Who*), **EGG** is built around **3 Core Pillars** (*"Your plan should be based on your worst days"*):

| Core Pillar | Brain Circuit | User Problem |
| :--- | :--- | :--- |
| **1. Cognitive Load** | *What Circuit* (Working Memory) | Big goals overwhelm working memory and cause task paralysis. |
| **2. Time & Flow** | *When Circuit* (Time Blindness) | Time blindness makes estimating task duration and effort difficult. |
| **3. Emotional Weight & Energy** | *Why & Who Circuits* (Emotion & Self-Awareness) | Manual fatigue logging causes burnout on low-energy days. |

---

## 2. Project Modules

Each module is self-contained—see its own `README.md` for architecture, setup, and details:

| Module | Status | Pillars | Description |
| :--- | :--- | :--- | :--- |
| **[`local/telemetry/`](local/telemetry/README.md)** | **Up & Running (v1.0)** | Pillars 2 & 3 | 100% local, privacy-preserving fatigue telemetry and observability dashboards. See also how we got here in the [Telemetry Process Docs](https://developingpontus.github.io/Microservice-egg/telemetry/). |
| **[`local/ui/`](local/ui/README.md)** | **Planned** | Pillars 1 & 3 | Mobile-first ADHD client interface adapting task steps to real-time energy. |
| **[`server/`](server/README.md)** | **Planned** | Pillar 1 | Shared task-decomposition service (never receives personal telemetry). |

---

## 3. Team & Attribution

- **Pontus Olsson**: DevOps, Backend & System Architecture (`local/telemetry/`, `server/`, CI/CD).
- **Julia Ermanbriks**: UX Research, ADHD Executive Function Brief, Brand Identity, and Mobile-First UI Design (`local/ui/`).
