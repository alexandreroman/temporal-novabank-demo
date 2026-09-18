---
name: "Compose healthchecks live only on the temporal service"
description: "App images carry no healthcheck; temporal's is load-bearing for the depends_on gates"
type: project
---

# Compose healthchecks live only on the temporal service

In `compose.yml`, the three services built from this repository — `worker`,
`frontend` and `backoffice` — carry no `healthcheck`. The `temporal` service
carries one, and it is load-bearing: all three app services gate their startup
on it through `depends_on: temporal: condition: service_healthy`.

**Why:** an HTTP probe on the app images would cost machinery none of them
carries for any other reason. The worker is a non-web Spring Boot application:
it opens no listening socket, `spring.main.keep-alive: true` is what keeps its
JVM running, and probing an `/actuator/health` URL would mean adding both a web
starter to the POM and an HTTP client to the image, since
`eclipse-temurin:25-jre` ships no `curl`, `wget` or `nc`. Nothing in the file
declares `depends_on` on an app service's health either, so a probe there
reports into the void — and a probe that cannot succeed marks containers
unhealthy in `docker compose ps` without affecting the stack, which reads as a
broken app rather than a broken probe.

**How to apply:** leave the app services without a `healthcheck`, and never
remove `temporal`'s. The `/healthz` routes in `frontend/server/routes/` and
`backoffice/server/routes/` stay available for checks outside Compose — a
Kubernetes probe, a manual curl during development — and are deliberately not
wired to a Compose healthcheck. Adding a worker probe means re-adding a web
starter and an HTTP client, so weigh it against the fact that no orchestration
in this repository consumes the result.
