# BotHub

BotHub is a local educational web app for browsing, creating, and chatting with bots whose roles are defined by meta-prompts. Users choose an available language model and spend Botties on successful model requests. Use synthetic test data and keep the app out of production.

## Project documentation

- [Product specification](docs/product-specification.md) defines MVP behavior and open product decisions.
- [Training vulnerabilities](docs/VULNERABILITIES.md) lists the required application security exercise topics.
- [Entity domain model](docs/entity-domain-model.md) defines the proposed PostgreSQL schema.
- [Architecture](docs/architecture.md) describes the stack and local environment.
- [API conventions](docs/api-conventions.md) defines the proposed HTTP and JSON rules shared by all endpoints.
- [Development plan](docs/plan.md) defines the delivery sequence for the first usable release.

## Local infrastructure

Use `podman compose` as the preferred way to start and manage PostgreSQL and Redis. The frontend and backend run on the host.

On macOS, check the VM with `podman machine list`. Run `podman machine init --now` if no VM exists or `podman machine start` if the default VM is stopped. Install the Compose provider with `brew install podman-compose` if needed. [Podman machine documentation](https://docs.podman.io/en/stable/markdown/podman-machine.1.html) · [Podman Compose documentation](https://docs.podman.io/en/stable/markdown/podman-compose.1.html)

Create a local `.env` with shell-compatible assignments for `POSTGRES_PASSWORD` and `REDIS_PASSWORD`. Quote values containing shell special characters. Git ignores this file.

For the first backend start against a fresh database, also set `BOTHUB_BOOTSTRAP_ADMIN_EMAIL` and `BOTHUB_BOOTSTRAP_ADMIN_PASSWORD` in `.env`. Use synthetic credentials and a valid email address. Flyway creates the initial administrator once and assigns a random display username. Later starts use the existing account, even if the bootstrap variables are changed or removed.

### Start services with Compose

Run these commands from the repository root for a fresh setup.

```sh
export PODMAN_COMPOSE_PROVIDER=podman-compose
set -a
. ./.env
set +a
podman compose up -d
podman compose ps
```

PostgreSQL uses database `appdb` and user `app` on `127.0.0.1:5432`. Redis listens on `127.0.0.1:6379`. Wait for both containers to report `healthy`.

### Reuse an existing PostgreSQL volume

If your data is already on a standalone Podman volume, find the volume with `podman volume ls`. For the previous BotHub setup, create a local `compose.local.yml` in the repository root with the following contents. Use the actual volume name if it differs. Git ignores this override.

```yaml
volumes:
  pgdata:
    name: bothub-pgdata
    external: true
```

Use the password already set for the database user. If the previous standalone containers are running, stop them with `podman stop bothub-postgres bothub-redis` to free the ports. With the environment loaded as above, use the same Compose files for this setup's startup, status checks, and shutdown.

```sh
podman compose -p bothub -f docker-compose.yml -f compose.local.yml up -d
podman compose -p bothub -f docker-compose.yml -f compose.local.yml ps
```

## Run the application

Use Node.js 24 with npm, JDK 25, and Maven 3.9 or 3.10. The runtime versions are recorded in [`.nvmrc`](.nvmrc) and [`.java-version`](.java-version). Check that `mvn --version` reports Java 25.

On macOS with Homebrew, set `JAVA_HOME` to select JDK 25.

```sh
export JAVA_HOME="$(brew --prefix openjdk@25)/libexec/openjdk.jdk/Contents/Home"
export PATH="$JAVA_HOME/bin:$PATH"
```

Start PostgreSQL and Redis first. In one terminal, load the same `.env` file used for local infrastructure and start the backend from the repository root.

```sh
set -a
. ./.env
set +a
cd backend
mvn spring-boot:run
```

In another terminal, start the frontend from the repository root.

```sh
cd frontend
npm ci
npm run dev
```

Open [BotHub](http://127.0.0.1:5173) to browse published bots. The **BotHub home** link opens the catalog from any page. Visitors can choose **Sign in** in the header. Once signed in, open the menu under your username for **Account**, **My Bots**, and **Sign out**. Administrators also get **Administration**. From the sign-in page, you can register a regular account or sign in with the bootstrap administrator credentials. The account page shows your Bottie balance and lets you edit your public username. Open **My Bots** to create, edit, publish, unpublish, or delete your bots. Administrators can switch between **My Bots** and **All bots** above the list. **Administration** opens the saved model list. Use **Add model** to create a configuration or **Edit** to update one and test its connection. For local Ollama, use `http://127.0.0.1:11434/v1`, the exact tag from `ollama list`, and an empty API token. Vite proxies requests under `/api` to Spring Boot at `http://127.0.0.1:8080`.

From a published bot’s detail page, choose **Start chat**. Sign in if prompted, check your Bottie balance and each model’s price, then select a model and send a message. A saved reply deducts its price once and updates the displayed balance. If the chat reports insufficient Botties, choose a cheaper model or refresh after another send completes. Reopen the same chat to recover its messages and saved model. If the saved model was removed, choose an available model before sending again. After an interrupted send, use **Refresh chat** to check both the history and balance before submitting another message.

### Reset a local test password

Run the backend in a private local terminal to enable password reset links. If the root `.password-reset.env` is missing, create it from the repository root. Git ignores the file.

```sh
(umask 077; set -C; key=$(openssl rand -base64 32) && \
  printf "export BOTHUB_PASSWORD_RESET_SIGNING_KEY='%s'\n" "$key" > .password-reset.env)
```

From the repository root, start the backend with console delivery enabled. If the backend is already running, stop it first so the new process inherits these settings.

```sh
set -a
. ./.env
set +a
. ./.password-reset.env
BOTHUB_PASSWORD_RESET_CONSOLE_ENABLED=true mvn -f backend/pom.xml spring-boot:run
```

Use **Sign in → Reset password** and enter the email of an active synthetic account. Look for `Password reset link:` in the backend terminal. The form shows the same acknowledgment for every valid email address, including addresses that have no active account. The link opens the local frontend on `127.0.0.1:5173` and expires after 15 minutes. Enter and confirm the new password, then sign in again. Leave console delivery disabled when backend terminal output is collected or shared.

### Save test cards and buy Botties

Open **Account → Payment methods** and choose **Add card**. Use synthetic text such as `Demo card`, `synthetic-card-0042`, `07`, `2035`, and `demo-cvc`. The saved card shows `****0042`. Use **Edit** to view or update the display name and expiration. Leave the number and CVC inputs empty to keep the saved values. Use **Delete** and **Confirm delete** to remove a card.

Under **Buy Botties**, choose a package and a saved card, then choose **Review purchase** and **Confirm purchase**. A 500-Bottie purchase costs a simulated USD 10 and raises a new account's balance from 150 to 650. If a confirmation is interrupted, the page checks the current balance before enabling another confirmation. Use **Refresh balance** if that check fails.

### Backend logs

The backend terminal shows readable text logs by default. Each API request records its method, normalized route, status, duration in milliseconds, and request ID. The route is `[unmatched]` when Spring MVC supplies no route template, including for requests rejected by Spring Security. When available, the `problem` field contains the response’s Problem Details code. The response includes the same ID in `X-Request-ID`, which you can find in the browser's Network tab and use to locate related account and model events. Account events cover successful registration, sign-in success and failure, daily rewards, username changes, and sign-out. Model events cover successful list and detail operations, committed model writes, and connection-test outcomes. They include account and model IDs when available and a stable reason for connection-test failures. Model credentials, settings, and provider payloads are omitted.

To switch the backend terminal to JSON, load `.env` as usual and run this from `backend/`.

```sh
LOGGING_STRUCTURED_FORMAT_CONSOLE=logstash mvn spring-boot:run
```

## Development checks

From `frontend/`, run `npm ci`, `npm run lint`, `npm run format:check`, `npm test`, and `npm run build`. Use `npm run format` to apply Prettier formatting.

From `backend/`, run `mvn verify` to run JUnit tests, build the executable JAR, and check Java lint and formatting. Use `mvn spotless:apply` to apply Java formatting.

The [GitHub Actions workflow](.github/workflows/ci.yml) runs these checks on pushes and pull requests. The default test suites require no local services or credentials.

### Run the PostgreSQL integration tests

Use the PostgreSQL instance already running for local development. The bootstrap, account, model, bot, chat, and payment tests use isolated scratch schemas in `appdb` and drop them after the tests. The configured database user needs permission to create schemas.

Run the migration and concurrency tests from the repository root. A separate test JVM for each class releases its connection pool before the next class starts.

```sh
set -a
. ./.env
set +a
BOTHUB_TEST_JDBC_URL=jdbc:postgresql://127.0.0.1:5432/appdb \
BOTHUB_TEST_POSTGRES_USER=app \
BOTHUB_TEST_POSTGRES_PASSWORD="$POSTGRES_PASSWORD" \
mvn -f backend/pom.xml -DreuseForks=false \
  -Dtest=BootstrapAdministratorPostgresTest,AccountPostgresTest,ModelPostgresTest,BotPostgresTest,ChatPostgresTest,PaymentPostgresTest test
```

Export `BOTHUB_TEST_OLLAMA_MODEL` with an installed tag from `ollama list` before running the tests to exercise the existing Ollama service. `ModelPostgresTest` checks the administrator’s connection test and model lifecycle through MockMvc. `ChatPostgresTest` checks the paid release flow in process, from model setup and bot publication through catalog search, registration, and two 5-Bottie replies. It verifies both charges, the saved model and reopened history, and sign-out. The remaining chat integration cases use a stub provider. `PaymentPostgresTest` verifies the V4-to-V5 migration, the purchase flow from 150 to 650 Botties through MockMvc, and row-lock behavior when purchases overlap with card deletion, chat charges, or sign-in rewards. To run only the payment checks, use `-Dtest=PaymentHttpTest,PaymentPostgresTest` with the same database environment.

### Run the Redis catalog integration test

Use the Redis instance already running for local development. The test uses a unique cache key and deletes that key when it finishes. Run the test from the repository root.

```sh
set -a
. ./.env
set +a
BOTHUB_TEST_REDIS_PASSWORD="$REDIS_PASSWORD" \
mvn -f backend/pom.xml -Dtest=CatalogRedisTest test
```
