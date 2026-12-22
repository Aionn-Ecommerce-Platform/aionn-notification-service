# Aionn Notification Service

Notification dispatch and inbox microservice for the Aionn platform, built with Java 21 and Spring Boot 4.1.2. It owns notification templates, notifications, delivery attempts, subscriptions, and device tokens, and delivers over in-app, email, SMS, push, and realtime STOMP channels. It does not own user profiles, preferences, or recipient addresses; those are resolved through identity contract ports.

## Architecture

The service exposes REST APIs under `/api/v1/notifications/**` on port `8088`, a STOMP WebSocket endpoint at `/ws/notifications`, and internal contract RPC endpoints under `/internal/rpc/notification/**`. State lives in PostgreSQL (`aionn_notification`); notification requests arrive through Kafka integration events from other services or direct contract calls from identity.

```mermaid
flowchart LR
    Client["Clients via gateway"] --> API["aionn-notification-service :8088"]
    Kafka["Kafka integration events"] --> App
    Other["aionn-identity-service"] -->|IdentityNotificationPort| API

    API --> App["Delivery orchestrator / dispatch service"]
    App --> PG[("PostgreSQL · aionn_notification")]
    App --> Realtime["STOMP /ws/notifications<br/>/user/queue/notifications"]
    App --> Email["Email provider<br/>logging or SMTP"]
    App --> SMS["SMS provider<br/>logging or Twilio"]
    App --> Push["Push provider<br/>logging"]
    App --> Identity["aionn-identity-service"]
    App --> Catalog["aionn-catalog-service"]
    App --> Ordering["aionn-ordering-service"]
```

Service map:

- `aionn-notification-service` (`SERVER_PORT`, default `8088`): REST API, STOMP realtime, Kafka event listeners, and internal contract RPC.
- PostgreSQL database `aionn_notification` (Flyway `V9.0`): notification_templates, notifications, notification_delivery_attempts, device_tokens, notification_subscriptions. Templates are seeded by the migration.
- Kafka: consumes integration events from identity, catalog, inventory, shipping, and chat (shared consumer/inbox wiring); publishes no outbound integration events.
- Inbound contract port exposed through internal RPC: `IdentityNotificationPort` (registration/email/phone OTP, password-changed, email-changed, phone-changed for identity).
- Outbound contract calls: identity (`RecipientResolverPort` for email/SMS/in-app recipients, `NotificationPreferenceQueryPort` for per-channel preferences), catalog (`MerchantQueryPort`, `MerchantFollowerQueryPort`), ordering (`OrderQueryPort`) for event context.
- External providers: SMTP or logging email sender, Twilio or logging SMS sender, logging push sender (browser push subscription metadata/VAPID public key is exposed, but no web-push delivery sender is wired), in-app sender, and STOMP realtime broadcasting.

## What it does

- **Event-driven dispatch:** Kafka listeners translate integration events into notifications using templates: identity (`PasswordResetRequested`, `PasswordChanged`, `EmailChanged`, `PhoneChanged`), inventory (`SafetyStockBreached` dispatches a low-stock notification to the merchant owner; `StockCommitted` and `StockReservationFailed` are logging-only listeners and enqueue no notification), shipping (`ShipmentDeliveryFailed`, `ShipmentReturned`), catalog (`MerchantFollowerNotification`, `ProductBackInStock`), and chat (`MessageSent`).
- **Direct contract dispatch:** `IdentityNotificationPort` lets identity enqueue OTP and security notifications directly (`identity.registration-otp`, `identity.email-otp`, `identity.phone-otp`, `identity.password-changed`, `identity.email-changed`, `identity.phone-changed`).
- **Inbox and delivery lifecycle:** dispatch by event/template or custom notification (`SYSTEM_ADMIN`), persist notifications and delivery attempts, track sent/failed/delivery-unknown states, retry `PENDING` notifications in batches, mark read, soft-delete, fetch one, list my notifications with paging, and unread count. After three failures or an ambiguous delivery outcome a notification becomes `FAILED`; the retry sweep does not pick up `FAILED` rows, so restoring the provider alone will not deliver them.
- **Channels and preferences:** per-channel enable flags, rate limits per minute (email/SMS/push/in-app), recipient resolution via identity (default `NOTIFICATION_RECIPIENT_PROVIDER=identity`), notification preference lookup, locale defaults (`vi-VN`, English `en-US`), and provider selection by configuration (`logging` or `smtp` for email, `logging` or `twilio` for SMS).
- **Subscriptions and devices:** read/update my notification subscription settings, register/remove/list device tokens, and expose the VAPID public key for browser push subscriptions.
- **Realtime:** persists the notification first, then broadcasts `NOTIFICATION_CREATED` to `/user/queue/notifications` after transaction commit over STOMP (`/ws/notifications`); clients can recover through inbox polling if realtime fails.
- **Analytics:** admin/CS campaign notification analytics (`/api/v1/notifications/analytics` and `/campaigns`).

## API surface

All REST responses use the shared `ApiResponse<T>` envelope. Protected endpoints require a valid `Authorization: Bearer <access token>`; admin endpoints enforce role authorities.

| Route group | Purpose |
| --- | --- |
| `/api/v1/notifications` | Dispatch by event / custom (`SYSTEM_ADMIN`), list my notifications, unread count, get, mark read, delete (authenticated). |
| `/api/v1/notifications/subscriptions/me` | Get/update channel subscription, register/remove/list device tokens (authenticated). |
| `/api/v1/notifications/push/public-key` | VAPID public key for browser push subscriptions (authenticated). |
| `/api/v1/notifications/analytics`, `/analytics/campaigns` | Campaign and notification analytics (`SYSTEM_ADMIN` or `CS_ADMIN`). |
| `/ws/notifications` | STOMP endpoint (simple broker `/topic`, `/queue`, user destination `/user/queue/notifications`). |
| `/internal/rpc/notification/**` | Internal contract RPC (includes `IdentityNotificationPort`); blocked from outside by the gateway. |

## Data and messaging

Flyway `V9.0__init_notification_schema.sql` creates `notification_templates`, `notifications`, `notification_delivery_attempts`, `device_tokens`, and `notification_subscriptions` and seeds localized templates.

Consumed integration events: identity (`PasswordResetRequested`, `PasswordChanged`, `EmailChanged`, `PhoneChanged`), inventory (`SafetyStockBreached`, `StockCommitted`, `StockReservationFailed`), shipping (`ShipmentDeliveryFailed`, `ShipmentReturned`), catalog (`MerchantFollowerNotification`, `ProductBackInStock`), chat (`MessageSent`). Identity direct notifications use the `IdentityNotificationPort` internal RPC instead of Kafka events. Delivery failures are recorded as attempts and persisted notification status; realtime delivery is best-effort after commit.

## Background jobs

Scheduled jobs use ShedLock so only one instance runs each task:

| Job | Schedule | Purpose |
| --- | --- | --- |
| Notification retry | Fixed delay, default `30000ms`, batch `100` | Find `PENDING` notifications (rejected submissions, provider failures, restarts) and retry delivery; `FAILED` notifications are not selected. Controlled by `NOTIFICATION_RETRY_ENABLED`. |

## Configuration

Secrets are supplied through environment variables (local `envs/notification.env`; Kubernetes `aionn-runtime` plus `aionn-db-notification`). Never commit real values.

| Variable | Default | Purpose |
| --- | --- | --- |
| `SERVER_PORT` | `8088` | HTTP port. |
| `POSTGRES_HOST`, `POSTGRES_LOCAL_PORT`, `POSTGRES_DB`, `POSTGRES_USER`, `POSTGRES_PASSWORD` | `localhost`, `5432`, `aionn_notification`, `postgres`, `postgres` | Notification database connection. |
| `DB_POOL_MAX_SIZE`, `DB_POOL_MIN_IDLE` | `10`, `2` | Hikari pool bounds. |
| `REDIS_HOST`, `REDIS_LOCAL_PORT`, `REDIS_PASSWORD` | `localhost`, `6379`, empty | Standard platform Redis connection. |
| `SPRING_KAFKA_BOOTSTRAP_SERVERS` | unset | Kafka bootstrap servers for consuming integration events. |
| `EUREKA_CLIENT_ENABLED`, `EUREKA_URL` | `true`, `http://localhost:8761/eureka/` | Eureka discovery in local Compose; Kubernetes disables it and uses Service DNS. |
| `NOTIFICATION_EMAIL_ENABLED`, `NOTIFICATION_SMS_ENABLED`, `NOTIFICATION_PUSH_ENABLED`, `NOTIFICATION_IN_APP_ENABLED` | `true` | Channel enable flags. |
| `NOTIFICATION_EMAIL_PROVIDER`, `NOTIFICATION_EMAIL_FROM`, `NOTIFICATION_EMAIL_DEFAULT_SUBJECT` | `logging`, empty, `Aionn notification` | Email provider and defaults. |
| `NOTIFICATION_SMTP_HOST`, `..._PORT`, `..._USERNAME`, `..._PASSWORD`, `..._AUTH`, `..._STARTTLS` | `localhost`, `1025`, empty, empty, `false`, `false` | SMTP settings when `NOTIFICATION_EMAIL_PROVIDER=smtp`. |
| `NOTIFICATION_SMS_PROVIDER`, `TWILIO_ACCOUNT_SID`, `TWILIO_AUTH_TOKEN`, `TWILIO_FROM_PHONE_NUMBER` | `logging`, empty, empty, empty | SMS provider (`logging` or `twilio`). |
| `NOTIFICATION_PUSH_PROVIDER`, `NOTIFICATION_WEB_PUSH_PUBLIC_KEY` | `logging`, empty | Push provider and VAPID public key. Only the logging push sender is wired; changing the provider name alone does not enable delivery. Disable push (`NOTIFICATION_PUSH_ENABLED=false`) in `prod` and other non-local profiles until a real push sender exists, because startup validation rejects `logging` outside local dev profiles. |
| `NOTIFICATION_RECIPIENT_PROVIDER` | `identity` | Recipient resolver provider. |
| `NOTIFICATION_RATE_LIMIT_ENABLED`, `..._EMAIL_PER_MINUTE`, `..._SMS_PER_MINUTE`, `..._PUSH_PER_MINUTE`, `..._IN_APP_PER_MINUTE` | `true`, `60`, `60`, `60`, `60` | Per-channel rate limits. |
| `NOTIFICATION_DEFAULT_LOCALE`, `NOTIFICATION_ENGLISH_LOCALE` | `vi-VN`, `en-US` | Template locales. |
| `NOTIFICATION_RETRY_ENABLED`, `..._DELAY_MS`, `..._BATCH` | `true`, `30000`, `100` | Retry sweep policy. |
| `OTEL_EXPORTER_OTLP_TRACES_ENDPOINT`, `OTEL_TRACES_SAMPLER_PROBABILITY` | `http://localhost:4318/v1/traces`, `1.0` | OpenTelemetry trace export. |

Startup validation rejects `logging` email/SMS/push providers in `prod` and other non-local profiles (they are accepted only in local dev profiles, where messages are logged); for `smtp` in `prod`, `NOTIFICATION_EMAIL_FROM` is also required. Push has no real sender wired yet, so keep it disabled outside local until one is implemented.

## Development

Requires Java 21 and a working Docker-compatible container runtime (`ServiceContextSmokeTest` starts PostgreSQL and Redis with Testcontainers). Tests use JUnit 5, Spring slices, Testcontainers for the full Spring context smoke test, and shared test support. The build resolves `com.aionn.platform:shared-*` artifacts from GitHub Packages or `mavenLocal`; set `GITHUB_ACTOR` and `GITHUB_TOKEN` (or Gradle properties `gpr.user`/`gpr.key`) before building a clean checkout, or install the shared artifacts to `mavenLocal`.

```bash
chmod +x ./gradlew
./gradlew test
./gradlew bootRun
./gradlew bootJar
```

Build and run the container image (the Dockerfile copies the already-built boot jar). The example joins the workspace Compose network `aionn_default` (project name `aionn`) so `postgres-notification`, `redis`, `kafka`, `aionn-discovery`, and other service names resolve; start the Compose dependencies first and set the placeholder values locally:

```bash
chmod +x ./gradlew
export POSTGRES_PASSWORD='change-me'
export REDIS_PASSWORD='redis'
./gradlew bootJar
docker build -t aionn-notification-service .
docker run --rm -p 8088:8088 --network aionn_default \
  -e POSTGRES_HOST=postgres-notification \
  -e POSTGRES_USER=aionn_notification_app \
  -e POSTGRES_PASSWORD="$POSTGRES_PASSWORD" \
  -e REDIS_HOST=redis \
  -e REDIS_PASSWORD="$REDIS_PASSWORD" \
  -e EUREKA_URL=http://aionn-discovery:8761/eureka/ \
  -e SPRING_KAFKA_BOOTSTRAP_SERVERS=kafka:9092 \
  aionn-notification-service
```

In the workspace Docker Compose stack, start it with `infra/scripts/start-local.ps1`; the service connects to `postgres-notification`, Redis, Eureka, and Kafka, and reads optional overrides from `envs/notification.env`. The default email provider is `logging`; if switched to `smtp`, SMTP defaults to `localhost:1025`. Local demo notifications can be seeded with `infra/scripts/seed-demo.ps1`. In Kubernetes, `aionn-infra` runs `aionn-notification-service` as one Deployment with startup/readiness/liveness probes on `/actuator/health*`; the SMTP health indicator is disabled so a missing SMTP server does not mark the app down.
