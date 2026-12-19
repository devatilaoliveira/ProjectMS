# ProjectMS — Space Mission Simulator

ProjectMS simulates space mission preparation through repeatable scenarios such as fuel shortages, delays, and successful reservations. The project is a hands-on way to learn how to build, test, and run independent services that communicate over HTTP.

| Service | MVP responsibility | Local Swagger UI |
| --- | --- | --- |
| Mission Control | Accepts mission requests and tracks missions and preparation attempts. | <http://localhost:8081/swagger-ui.html> |
| Logistics | Tracks fuel inventory and reserves fuel for preparation attempts. | <http://localhost:8082/swagger-ui.html> |

The repository currently contains the two Spring Boot starter projects. The Swagger UI links become available after the [service configuration and OpenAPI setup](plans/mission-simulator/implementation-step-by-step.md#37-initial-service-configuration) are in place and the services are running. In the MVP, each service owns its schema in the shared local PostgreSQL database.

## Local prerequisites

- Eclipse Temurin 25 LTS with `JAVA_HOME` pointing to the JDK.
- Docker Desktop running and Supabase CLI 3.4.0 or later.
- PowerShell for the commands below. Each service includes its own Gradle Wrapper.

## Run locally

From the repository root, run `supabase init` once if `supabase/config.jsonc` is missing. ProjectMS uses ports `15432` (PostgreSQL) and `15433` (Studio), configured under `db.port` and `studio.port` in `supabase/config.jsonc`. These are outside the default Windows dynamic TCP port range (49152-65535), where virtual networking can reserve port blocks. If initializing a new configuration, set these two ports before starting Supabase. Run the following commands to start PostgreSQL and Supabase Studio and see their connection details.

```powershell
supabase start --exclude 'kong,gotrue,mailpit,realtime,postgrest,storage-api,imgproxy,edge-runtime,logflare,vector,supavisor'
supabase status
```

PostgreSQL listens on `localhost:15432`. Studio opens at <http://localhost:15433>. If the local stack is already running with different services, run `supabase stop` before starting it with the exclusions above.

Each service keeps its local defaults in an `environment/.env.example` template. Set the values in that service's PowerShell terminal before starting it.

- [Mission Control environment template](services/mission-control/environment/.env.example)
- [Logistics environment template](services/logistics/environment/.env.example)

Once the MVP database and service configuration are in place, start each service with `.\gradlew.bat bootRun` from its directory in a separate PowerShell terminal. Follow the [MVP startup order](plans/mission-simulator/implementation-step-by-step.md#44-run-both-services) to apply the database migrations and load the Logistics fixture.

Press `Ctrl+C` in each service terminal to stop it. From the repository root, run `supabase stop` to stop the local database and Studio while preserving local data.

## IntelliJ IDEA SQL setup

Both services use PostgreSQL. If IntelliJ reports **SQL dialect is not configured** inside a Java SQL string, open **Settings → Languages & Frameworks → SQL Dialects** and set **Project SQL Dialect** to **PostgreSQL**. This applies to the whole project, so you can set it once for all queries. [IntelliJ SQL dialect settings](https://www.jetbrains.com/help/idea/settings-languages-sql-dialects.html)

The dialect lets IntelliJ check PostgreSQL syntax. For table and column completion, [connect IntelliJ to local PostgreSQL](plans/mission-simulator/implementation-step-by-step.md#optional-postgresql-connection-in-intellij-idea), select `mission_control` and `logistics` in the data source's **Schemas** tab, and refresh the connection after migrations create the tables.

## Project plans

- [Architecture and learning roadmap](plans/mission-simulator/architecture-and-learning-roadmap.md)
- [Step-by-step implementation plan](plans/mission-simulator/implementation-step-by-step.md)
