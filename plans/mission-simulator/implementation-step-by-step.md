# Space Mission Simulator: Step-by-Step Implementation Plan

> **Status:** Technical plan; this document does not implement any services.  
> **Related architecture document:** [architecture-and-learning-roadmap.md](./architecture-and-learning-roadmap.md).  
> **Versions checked:** December 15, 2026. Recheck versions when implementation begins because releases change.

This plan uses the existing `ProjectMS` Git repository, which was initialized with IntelliJ IDEA's Spring Boot wizard. Run the PowerShell blocks from the `ProjectMS` project root unless a step specifies a different working directory.

## 1. Technical Decisions

| Area | Choice | Rationale and known limitation |
|---|---|---|
| Java | **Eclipse Temurin 25 LTS** | Java 25 is fully supported by Apache Kafka 4.4 and is the baseline for building and running the services. |
| Framework | **Spring Boot 4.2.0** | Provides HTTP APIs, configuration, and database integration without writing basic infrastructure by hand. |
| Build | **Gradle Wrapper 9.9.4** | The wrapper pins the version used by the project. Each service has its own wrapper and build, although both live in the same repository. |
| Local database | **Supabase CLI + local PostgreSQL** | Java uses JDBC and SQL/Flyway. We will not use the Java SDK or `service_role` keys: the learning case is a persistent backend connected directly to Postgres. |
| MVP data boundary | **One local Supabase database, two schemas** | A local Supabase project provides one `postgres` database, so `mission_control` and `logistics` are separate schemas within it. This teaches ownership and prevents shared tables, but the MVP does not isolate physical/logical databases or credentials. The limitation and later migration to dedicated roles are documented below. |
| Messaging | **Apache Kafka 4.4.0, in M5** | Start Kafka in Docker when there is a useful event consumer. Until then, HTTP integration teaches timeouts and partial failures without combining two new problems. |
| Testing | **JUnit Jupiter through Spring Boot Test** | The Spring Boot BOM manages versions. Testcontainers/PostgreSQL is introduced later for automated integration tests against a real database. |
| Nullability | **NullAway + JSpecify** | “Null-alway” was interpreted as **NullAway**. It analyzes code during compilation using nullability annotations; it is not a production runtime dependency. |
| API contract and exploration | **OpenAPI YAML + local Swagger UI** | Files under `contracts/openapi/` are the versioned contracts; Swagger UI displays them and lets us send requests from a browser without building a custom frontend. |
| Inter-service contract | **Synchronous REST/JSON in the MVP** | Requests use a stable attempt identity to allow safe replay. |
| Repository | **Monorepo with independent builds** | One folder per service simplifies navigation; separate wrappers and builds preserve each service's ability to compile and package independently. There is no shared domain library in the MVP. |

### Eclipse Temurin 25 and Kafka

Use Eclipse Temurin 25 LTS for local development and the application containers. Apache Kafka 4.4 lists Java 25 as fully supported. The Kafka broker runs in KRaft mode with the Java runtime bundled in the official Docker image. In M5, verify that the services running on Temurin 25 can publish to and consume from that broker using the Kafka client version managed by Spring Boot.

### Supabase and Data Isolation

The local Supabase database is PostgreSQL, accessible through JDBC at `localhost:15432`. In the MVP, services have separate schemas and Flyway migrations but share one database instance and initially use one local development credential. This keeps the first integration small. **Do not publish this configuration or reuse the local credential.** In M6, create distinct PostgreSQL roles, grant each access only to its own schema, and load local passwords from environment variables. An optional later milestone can create a separate database/project per service to demonstrate stricter isolation.

> **Term — database per service:** Each service owns the data and migrations that represent its domain. This is an ownership rule, not necessarily one physical server per service. The MVP's schema-per-service arrangement respects ownership but does not provide complete isolation through dedicated databases and users. In particular, Logistics must not query Mission Control tables or vice versa.

## 2. How Milestones Map to the Concept Table

The IDs match the concept table in [architecture-and-learning-roadmap.md](./architecture-and-learning-roadmap.md).

| ID | Concept | First practice location |
|---|---|---|
| C01 | Service boundaries and trade-offs | Decide what belongs to Mission Control and Logistics in M1; later decide whether Weather, Vehicle, and History warrant separate services |
| C02 | Data ownership / database per service | Separate schemas and migrations in M1; dedicated roles in M6; optional database isolation in M7 |
| C03 | Communication, APIs, and contracts; HTTP versus events | OpenAPI, Swagger UI, and REST in M0/M1; compare with Kafka events in M5 |
| C04 | Resilience: timeouts, retries, circuit breakers, and bulkheads | Bounded timeout and retry in M2; circuit breakers and concurrency limits later |
| C05 | Eventual consistency, Saga, and compensation | Persisted Saga and reservation release in M4 |
| C06 | Idempotency, duplicates, and delivery | Mission key and attempt ID in M1; idempotent consumer in M5 |
| C07 | Fan-out, performance, and backpressure | Chained calls and concurrency in M2/M7 |
| C08 | Logs, metrics, and traces | Correlation IDs in M1; distributed observability in M6 |
| C09 | Unit, integration, and contract testing | JUnit from M1; Postgres Testcontainers in M2; consumer contract in M6 |
| C10 | Transactional outbox | Write the mission change and event in the same local commit in M5 |
| C11 | Configuration, health, and independent deployment | Separate builds from M0; containers and health checks in M6/M7 |
| C12 | Gateway, discovery, and load balancing | Optional exercise in M7, after several services exist |
| C13 | Inter-service security and credentials | Database roles and internal authentication in M6 |
| C14 | CQRS and event sourcing | Read projection in M5/M8; event sourcing is optional for comparison, not a requirement |
| C15 | Kubernetes, service mesh, and advanced topics | Optional experiments after the earlier milestones |

Interview likelihood remains qualitative and role-specific; see the assessment in the concept table. The sequence prioritizes topics that commonly appear in backend interviews: data, APIs, concurrency, failures, testing, and ownership before advanced platform topics.

## 3. M0 — Install Tools and Create the Two Service Skeletons

**Concepts:** C01, C02, C03, C09, C11.  
**Milestone outcome:** both projects compile independently; Supabase starts locally; contracts are versioned. There is no business flow yet.

### 3.1 Install and Verify Eclipse Temurin 25 LTS

If you already have Eclipse Temurin 25, go straight to the version checks. If `winget` cannot find the package, download the Windows JDK MSI for your architecture from the [Temurin 25 releases page](https://adoptium.net/temurin/releases/?version=25).

```powershell
winget install --id EclipseAdoptium.Temurin.25.JDK --exact
```

Open a new PowerShell window and verify:

```powershell
java --version
javac --version
```

Both commands should report version 25. Check that `JAVA_HOME` points to the Temurin 25 JDK and that `PATH` resolves its `bin` directory first if you have multiple Java installations.

### 3.2 Set Up Docker Desktop and Supabase CLI

Docker Desktop is required for the local Supabase stack and later for Kafka and containerized services. If it is already installed, open the Docker menu from the Windows system tray, select **Check for updates**, and follow the prompts. You can also update from PowerShell if WinGet recognizes the installation. [Docker Desktop update FAQ](https://docs.docker.com/desktop/troubleshoot-and-support/faqs/releases/)

```powershell
winget upgrade --id Docker.DockerDesktop --exact
```

For a first-time installation:

```powershell
winget install --id Docker.DockerDesktop --exact
```

Once Docker Desktop is running, verify that Docker Engine and Compose are available:

```powershell
docker version
docker compose version
```

Use Supabase CLI 3.4.0 or later for the commands and configuration documented here. If a local Supabase stack is already running, back up its schema changes and data before upgrading the CLI. The local container upgrade procedure uses `supabase stop --no-backup`, which deletes the local data volumes. [Supabase CLI update guide](https://supabase.com/docs/guides/local-development/cli/getting-started#update-the-supabase-cli)

If you already installed the CLI through Scoop, update and verify it from PowerShell:

```powershell
scoop update supabase
supabase --version
```

For a first-time installation, install Scoop first if needed, then run:

```powershell
scoop bucket add supabase https://github.com/supabase/scoop-bucket.git
scoop install supabase
supabase --version
```

On first startup, Docker may download several Supabase images. This is separate from a Java build.

### 3.3 Create the Initial Repository Structure

Keep the existing Git repository and its history. IntelliJ's Spring Boot wizard used Spring Initializr to generate the original root starter with Java 25, Spring Boot 4.2.0, and Gradle 9.9.4. If the root starter is still present, keep it in place until the two service builds pass their tests. [IntelliJ IDEA Spring Boot wizard](https://www.jetbrains.com/help/idea/spring-boot.html)

Open PowerShell in the existing `ProjectMS` root, the directory containing `.git/` and `plans/`. Run the directory setup and service generation blocks from there so the relative paths resolve inside this repository.

```powershell
New-Item -ItemType Directory -Force `
  plans\mission-simulator, `
  contracts\openapi, `
  scripts, `
  services\mission-control, `
  services\logistics, `
  supabase
```

From that same project root, run the Spring Initializr loop to create two independent Gradle projects, `services/mission-control` and `services/logistics`.

If both service folders already contain a `build.gradle` and `gradlew.bat`, skip the generation loop and continue with wrapper verification. If only one service is already generated, keep only the missing service in the `$services` list.

```powershell
$services = @(
  @{ Name = 'mission-control'; PackageName = 'dev.projectms.missioncontrol' },
  @{ Name = 'logistics'; PackageName = 'dev.projectms.logistics' }
)

foreach ($service in $services) {
  $servicePath = Join-Path 'services' $service.Name
  $zipPath = Join-Path $env:TEMP ($service.Name + '-' + [guid]::NewGuid().ToString('N') + '-starter.zip')
  New-Item -ItemType Directory -Force $servicePath | Out-Null
  if (Test-Path (Join-Path $servicePath 'build.gradle')) {
    throw "Service $($service.Name) already contains build.gradle; refusing to overwrite files."
  }

  $query = [ordered]@{
    type = 'gradle-project'
    language = 'java'
    bootVersion = '4.2.0'
    javaVersion = '25'
    groupId = 'dev.projectms'
    artifactId = $service.Name
    name = $service.Name
    packageName = $service.PackageName
    packaging = 'jar'
    configurationFileFormat = 'yaml'
  }
  $queryString = ($query.GetEnumerator() | ForEach-Object {
    '{0}={1}' -f $_.Key, [uri]::EscapeDataString([string]$_.Value)
  }) -join '&'

  try {
    Invoke-WebRequest -Uri ('https://start.spring.io/starter.zip?' + $queryString) `
      -OutFile $zipPath -UseBasicParsing -ErrorAction Stop
    Expand-Archive -LiteralPath $zipPath -DestinationPath $servicePath -ErrorAction Stop
  }
  finally {
    if (Test-Path $zipPath) { Remove-Item -LiteralPath $zipPath }
  }
}
```

Initializr generates the skeleton and Gradle Wrapper. Check each `gradle/wrapper/gradle-wrapper.properties`. Running Gradle on JDK 25 requires Gradle 9.1.0 or later. Pin both wrappers to 9.9.4. The official SHA-256 for `gradle-9.9.4-bin.zip` is `b2e9488498a2495d12f499d55c9a16fc48b1961ef051d384e13276e333de9f9b`. If a generated file contains a `distributionSha256Sum` for an older version, update it along with the version. If the generated wrapper does not start on JDK 25, download the official Gradle 9.9.4 distribution, verify this SHA, and run the `wrapper` task with it.

```powershell
Push-Location services\mission-control
.\gradlew.bat wrapper --gradle-version 9.9.4 --distribution-type bin
.\gradlew.bat wrapper --gradle-version 9.9.4 --distribution-type bin
Pop-Location

Push-Location services\logistics
.\gradlew.bat wrapper --gradle-version 9.9.4 --distribution-type bin
.\gradlew.bat wrapper --gradle-version 9.9.4 --distribution-type bin
Pop-Location
```

From the project root, verify both wrappers and run the generated tests. Each `Push-Location` runs Gradle inside the corresponding service folder.

```powershell
Push-Location services\mission-control
.\gradlew.bat --version
.\gradlew.bat test
Pop-Location

Push-Location services\logistics
.\gradlew.bat --version
.\gradlew.bat test
Pop-Location
```

Once both test runs pass, remove any remaining root starter files and its generated root `.gradle/` and `build/` directories. Keep each service's `build.gradle`, `settings.gradle`, and Gradle wrapper. Use the root `.gitignore` and `.gitattributes` for both services and remove the duplicate copies generated in the service folders.

After editing `build.gradle`, creating `package-info.java`, and placing the main class in an `@NullMarked` package, verify each service compiles:

```powershell
Push-Location services\mission-control
.\gradlew.bat classes
Pop-Location

Push-Location services\logistics
.\gradlew.bat classes
Pop-Location
```

> **Term — Gradle Wrapper:** `gradlew.bat` downloads and runs the version defined in the repository. Developers and CI use the same version without relying on a global Gradle installation.

#### Configure the IntelliJ IDEA Play Button

If the run configuration still shows `ProjectMS.main` as its classpath, IntelliJ is using the original root starter. Link both service builds so the IDE can find their Spring Boot classes.

1. With the `ProjectMS` repository open, go to **View → Tool Windows → Gradle**. Select **Link Gradle Project** and choose `services/mission-control/build.gradle`. Repeat for `services/logistics/build.gradle`.
2. Once both services appear in the Gradle tool window, right-click the old `ProjectMS` Gradle entry if it is still listed and select **Unlink Gradle Project**. [IntelliJ Gradle project linking](https://www.jetbrains.com/help/idea/gradle.html#link_gradle_project)
3. Open `MissionControlApplication.java`, click the green triangle next to `main()`, and choose **Run 'MissionControlApplication'**. IntelliJ creates a Spring Boot configuration for the service. Repeat for `LogisticsApplication.java`.
4. Select the service configuration from the top toolbar and click **Run**. If the IDE asks for a JDK, choose **Temurin 25**. [IntelliJ Spring Boot run configurations](https://www.jetbrains.com/help/idea/spring-boot.html)

To make the Play button run Gradle's `bootRun` task, open **Run → Edit Configurations**, add a **Gradle** configuration, select the linked service as the Gradle project, and enter `bootRun` in the **Run** field. [IntelliJ Gradle run configurations](https://www.jetbrains.com/help/idea/run-debug-gradle.html)

### 3.4 Create the Local Supabase Project

#### Start PostgreSQL and Studio for database work

Open Docker Desktop and run the commands below from the repository root. If `supabase/config.jsonc` is missing, run `supabase init` once. If ProjectMS is already running, run `supabase stop` first to apply the new exclusions while preserving local data. In `supabase/config.jsonc`, set `db.port` to `15432` and `studio.port` to `15433` before starting. These ports are outside the default Windows dynamic TCP range (49152-65535), avoiding conflicts with dynamically excluded ports. The repository configuration already includes these values.

```powershell
supabase start --exclude 'kong,gotrue,mailpit,realtime,postgrest,storage-api,imgproxy,edge-runtime,logflare,vector,supavisor'
supabase status
supabase db query "select 1;"
```

The query should return `1`. PostgreSQL listens on `localhost:15432`. Open <http://localhost:15433> and run `select 1;` in Studio's SQL Editor to check its database connection.

Docker Desktop should show three running ProjectMS containers: `supabase_db_ProjectMS`, `supabase_studio_ProjectMS`, and `supabase_pg_meta_ProjectMS`. Studio uses Postgres Meta for database access. Studio pages for services such as Auth, Storage, and Logs require their corresponding containers. [Supabase CLI startup flags](https://supabase.com/docs/reference/cli/supabase-start) · [Supabase CLI v3.4.0 Studio configuration](https://github.com/supabase/cli/blob/v3.4.0/apps/cli/src/commands/start/services/studio.service.ts)

#### Stop Supabase

Run `supabase stop` to shut down the stack and preserve your local data. Use `supabase stop --no-backup` only when you intend to delete the local volumes. Use `supabase db reset` when you intend to recreate the database from migrations and seeds. [Supabase CLI stop reference](https://supabase.com/docs/reference/cli/supabase-stop)

#### What the containers do

Mission Control and Logistics require PostgreSQL for JDBC connections and Flyway migrations. Studio and Postgres Meta support browser-based database work. The table uses the CLI service names in parentheses. [Supabase CLI service names](https://supabase.com/docs/reference/cli/supabase-start)

| Container | Needed for ProjectMS? | Utility for the project |
| --- | --- | --- |
| PostgreSQL (`supabase_db_ProjectMS`) | **Required** | Hosts the `mission_control` and `logistics` schemas. Both services connect on `localhost:15432`. |
| Supabase Studio (`studio`) | Optional for developers | Browser interface at `http://localhost:15433` for inspecting tables and running SQL. |
| Postgres Meta (`postgres-meta`) | Required for Studio database work | Gives Studio access to database metadata and supports its SQL tools. |
| Kong (`kong`) | Unused by the simulator | Routes requests to the Supabase APIs. The Java services expose their own HTTP endpoints. |
| PostgREST (`postgrest`) | Unused by the simulator | Exposes database tables and functions over REST. The Java services query PostgreSQL through JDBC. |
| Supabase Auth / GoTrue (`gotrue`) | Unused by the simulator | Manages user sign-in, sessions, and tokens. The simulator has no Supabase sign-in flow. |
| Mailpit (`mailpit`) | Unused by the simulator | Captures local test email, such as signup or password reset messages. |
| Realtime (`realtime`) | Unused by the simulator | Streams database changes over WebSockets. The plan uses Kafka for service events starting in M5. |
| Storage API (`storage-api`) | Unused by the simulator | Manages uploaded files in buckets. The simulator stores its data in PostgreSQL tables. |
| Image proxy (`imgproxy`) | Unused by the simulator | Resizes images served by Supabase Storage. |
| Edge Runtime (`edge-runtime`) | Unused by the simulator | Runs Supabase Edge Functions. Simulator logic runs in the Spring Boot services. |
| Logflare (`logflare`) | Optional for developers | Stores local Supabase service logs for viewing in Studio. |
| Vector (`vector`) | Optional for developers | Collects Supabase container logs and forwards them to Logflare. |
| Supavisor (`supavisor`) | Disabled in local config | Pools database connections. The JDBC configuration connects directly to PostgreSQL. |

### 3.5 First Files to Edit

Create or update these files before implementing the domain:

| File | Contents at this stage |
|---|---|
| `README.md` | Project goal, services, local prerequisites, start/stop commands, links to both plans, and local Swagger UI URLs |
| `.gitignore` | Ignore local secrets (`.env`, `.env.*` except `.env.example`), Gradle caches/build output, local Supabase state, IDE/OS files, logs, and temporary files |
| `services/mission-control/environment/.env.example`, `services/logistics/environment/.env.example` | Working defaults for a fresh local Supabase instance. Supply production credentials through the deployment platform's secret store. |
| `contracts/openapi/mission-control.yaml` | `POST /missions`, `GET /missions/{missionId}`, errors, and the idempotency key |
| `contracts/openapi/logistics.yaml` | `PUT /internal/reservation-attempts/{attemptId}`, reservation/rejection results, and conflicts |
| `services/mission-control/build.gradle` | Plugins, dependencies, Java 25 toolchain, JUnit, NullAway, Swagger UI, and OpenAPI resource-copy task |
| `services/logistics/build.gradle` | Same technical setup, changing only service identity/package and OpenAPI contract source |
| `.../src/main/resources/application.yml` | Port and datasource/Flyway configuration supplied through environment variables; local Swagger UI contract path |
| `.../src/main/java/.../*Application.java` | Initializr-generated main class; no mission/reservation logic yet |
| `.../src/main/java/.../package-info.java` | JSpecify `@NullMarked` for packages checked by NullAway |
| `supabase/config.jsonc` | Local configuration generated by the Supabase CLI |

#### Local environment examples

Create and commit one `.env.example` in each service's `environment/` folder. Each service runs in its own process and uses the same variable names, with its own port and database schema.

In `services/mission-control/environment/.env.example`, use the following values.

```dotenv
SERVER_PORT=8081
DB_URL=jdbc:postgresql://localhost:15432/postgres?currentSchema=mission_control
DB_USERNAME=postgres
DB_PASSWORD=postgres
LOGISTICS_BASE_URL=http://localhost:8082
```

In `services/logistics/environment/.env.example`, use the following values.

```dotenv
SERVER_PORT=8082
DB_URL=jdbc:postgresql://localhost:15432/postgres?currentSchema=logistics
DB_USERNAME=postgres
DB_PASSWORD=postgres
```

| Variable | Why it is needed |
| --- | --- |
| `SERVER_PORT` | Gives each service its own HTTP port so both can run at the same time. |
| `DB_URL` | Points JDBC to the local PostgreSQL database. The `currentSchema` parameter selects the service's schema. |
| `DB_USERNAME` and `DB_PASSWORD` | Use the disposable defaults for a fresh local Supabase database. Check `supabase status` if your local credentials differ. |
| `LOGISTICS_BASE_URL` | Tells Mission Control where to send reservation requests. |

Spring Boot reads the variables from the service process environment. The `.env.example` files document the values. Set them in each PowerShell terminal with `$env:NAME = 'value'` before running `.\gradlew.bat bootRun`, as shown in [section 4.4](#44-run-both-services). Keep personal overrides in an ignored file such as `.env.local` if you need to save them. [Spring Boot externalized configuration](https://docs.spring.io/spring-boot/reference/features/external-config.html)

#### Production configuration

Set ports and service URLs through the deployment configuration. Supply database credentials at runtime through the hosting platform's secret store or a server-side secret manager. If GitHub Actions performs the deployment, use environment secrets to pass credentials to the deployment target. Keep the example files limited to local defaults. When the deployment uses separate database roles, supply `DB_MIGRATOR_USERNAME` and `DB_MIGRATOR_PASSWORD` to Flyway and `DB_USERNAME` and `DB_PASSWORD` to the application. [GitHub Actions secrets](https://docs.github.com/en/actions/security-for-github-actions/security-guides/using-secrets-in-github-actions)

#### Java package annotations

Minimum contents for each `package-info.java` package checked by NullAway:

```java
@org.jspecify.annotations.NullMarked
package dev.projectms.missioncontrol;
```

For Logistics, use `package dev.projectms.logistics;`. If additional subpackages are included through `onlyNullMarked`, create a `package-info.java` with `@NullMarked` in each package to be analyzed.

### 3.6 M1 Java Dependencies

The Spring Boot BOM pins compatible versions of Spring, PostgreSQL, Flyway, and testing libraries. Do not declare individual versions for those dependencies.

Proposed base for both `build.gradle` files using the Groovy DSL:

```groovy
plugins {
    id 'java'
    id 'org.springframework.boot' version '4.2.0'
    id 'net.ltgt.errorprone' version '5.2.0'
    id 'net.ltgt.nullaway' version '3.3.0'
}

group = 'dev.projectms'
version = '0.0.1-SNAPSHOT'

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

repositories {
    mavenCentral()
}

dependencies {
    implementation platform('org.springframework.boot:spring-boot-dependencies:4.2.0')

    implementation 'org.springframework.boot:spring-boot-starter-webmvc'
    implementation 'org.springframework.boot:spring-boot-starter-validation'
    implementation 'org.springframework.boot:spring-boot-starter-restclient'
    implementation 'org.springframework.boot:spring-boot-starter-jdbc'
    implementation 'org.springframework.boot:spring-boot-starter-flyway'
    implementation 'org.springdoc:springdoc-openapi-starter-webmvc-ui:3.3.0'
    implementation 'org.jspecify:jspecify:1.0.1'
    runtimeOnly 'org.postgresql:postgresql'
    runtimeOnly 'org.flywaydb:flyway-database-postgresql'

    testImplementation 'org.springframework.boot:spring-boot-starter-webmvc-test'
    testRuntimeOnly 'org.junit.platform:junit-platform-launcher'

    errorprone 'com.google.errorprone:error_prone_core:2.53.0'
    errorprone 'com.uber.nullaway:nullaway:0.14.3'
}

nullaway {
    onlyNullMarked = true
    jspecifyMode = true
    error()
}

tasks.withType(Test).configureEach {
    useJUnitPlatform()
}

// In mission-control/build.gradle, copy the central contract into the static resources:
tasks.named('processResources') {
    from('../../contracts/openapi/mission-control.yaml') {
        into 'static'
        rename { 'openapi.yaml' }
    }
}
```

Repeat this setup in the second service, changing the contract source to `../../contracts/openapi/logistics.yaml`. springdoc 3.3.0 is the line compatible with Spring Boot 4.2; the BOM does not manage this dependency, so its version is explicit. Gradle places compile/test libraries on the appropriate classpaths; NullAway and Error Prone stay in the `errorprone` configuration, not the application runtime. The `spring-boot-starter-webmvc-test` starter already supplies the MVC test dependencies and JUnit Jupiter needed here. With Gradle 9, explicitly declaring the JUnit Platform Launcher in `testRuntimeOnly` avoids test discovery failures.

**Dependencies and tools for later milestones:**

| Milestone | Add |
|---|---|
| M2 | `testImplementation 'org.testcontainers:testcontainers-junit-jupiter'`; `testImplementation 'org.testcontainers:testcontainers-postgresql'`; `implementation 'io.github.resilience4j:resilience4j-retry:2.4.0'` and `implementation 'io.github.resilience4j:resilience4j-circuitbreaker:2.4.0'` for retry/circuit-breaker exercises |
| M5 | `implementation 'org.springframework.boot:spring-boot-starter-kafka'`; `testImplementation 'org.springframework.kafka:spring-kafka-test'` |
| M6 | `implementation 'org.springframework.boot:spring-boot-starter-actuator'`; `runtimeOnly 'io.micrometer:micrometer-registry-prometheus'`; `implementation 'org.springframework.boot:spring-boot-starter-opentelemetry'`; `implementation 'org.springframework.boot:spring-boot-starter-security'` for internal authorization |

The Spring Boot 4.2.0 BOM manages `spring-boot-starter-kafka`, Testcontainers 2.0.5 modules, the Prometheus registry, and the OpenTelemetry starter. Resilience4j has an explicit version because it is not part of the Spring Boot BOM; use the programmatic APIs from the `retry` and `circuitbreaker` modules to avoid coupling the exercise to a Spring Boot 4-specific starter.

### 3.7 Initial Service Configuration

Mission Control uses port 8081 and the `mission_control` schema; Logistics uses port 8082 and `logistics`. Example `application.yml` for Mission Control:

```yaml
server:
  port: ${SERVER_PORT:8081}

projectms:
  logistics:
    base-url: ${LOGISTICS_BASE_URL:http://localhost:8082}

spring:
  datasource:
    url: ${DB_URL:jdbc:postgresql://localhost:15432/postgres?currentSchema=mission_control}
    username: ${DB_USERNAME:postgres}
    password: ${DB_PASSWORD:postgres}
  flyway:
    default-schema: mission_control
    schemas: mission_control
    user: ${DB_MIGRATOR_USERNAME:${DB_USERNAME:postgres}}
    password: ${DB_MIGRATOR_PASSWORD:${DB_PASSWORD:postgres}}

springdoc:
  swagger-ui:
    url: /openapi.yaml
    disable-swagger-default-url: true
```

For Logistics, change the port to `8082` and the schema to `logistics`. Each build's `processResources` task copies its central YAML file to `static/openapi.yaml`; the springdoc property makes the UI load that contract. Set the corresponding local `servers.url` in each OpenAPI YAML file (`http://localhost:8081` or `http://localhost:8082`) and define `Idempotency-Key` as a required header parameter. Database defaults are for a freshly started local Supabase instance only. Before running, verify the URL, username, and password printed by `supabase status`. Do not use these defaults with a remote instance.

### 3.8 Define the OpenAPI Contract Boundaries

At the repository root, create `contracts/openapi/` beside `services/` and `supabase/`, then save the two files below. Each file describes an HTTP API that its service will implement in M1. [OpenAPI 3.1 specification](https://spec.openapis.org/oas/v3.1.0.html)

Use the following character limits for the MVP. Keep the limits aligned across the OpenAPI schemas, Java request validation, and PostgreSQL migration files. An over-length request should return `400 Bad Request` before attempting a database write. [PostgreSQL character types](https://www.postgresql.org/docs/17/datatype-character.html)

| Field | Maximum length | PostgreSQL type |
| --- | ---: | --- |
| SKU / fuel SKU | 64 | `varchar(64)` |
| Idempotency key | 255 | `varchar(255)` |
| Mission name | 150 | `varchar(150)` |
| Persisted status | 32 | `varchar(32)` with allowed-state constraint |
| Rejection reason | 500 | `varchar(500)` |

#### `contracts/openapi/mission-control.yaml`

```yaml
openapi: 3.1.0
info:
  title: ProjectMS Mission Control API
  version: 0.1.0
servers:
  - url: http://localhost:8081
paths:
  /missions:
    post:
      operationId: createMission
      summary: Create a mission and prepare its fuel reservation
      description: >-
        Replaying the same key and payload returns the existing mission and resumes
        its saved preparation attempt if it is pending. Reusing the key with a
        different payload returns 409. A new key after a rejection creates a new mission.
      parameters:
        - name: Idempotency-Key
          in: header
          required: true
          schema:
            type: string
            minLength: 1
            maxLength: 255
      requestBody:
        required: true
        content:
          application/json:
            schema:
              type: object
              required: [missionName, fuelUnits]
              properties:
                missionName:
                  type: string
                  minLength: 1
                  maxLength: 150
                fuelUnits:
                  type: integer
                  minimum: 1
            example:
              missionName: Lunar Survey 01
              fuelUnits: 10
      responses:
        '201':
          description: The mission exists and preparation has a terminal result.
          content:
            application/json:
              schema:
                $ref: '#/components/schemas/Mission'
        '202':
          description: The mission exists and preparation is pending.
          headers:
            Location:
              description: URI for looking up the mission, such as /missions/{missionId}.
              required: true
              schema:
                type: string
                format: uri-reference
          content:
            application/json:
              schema:
                $ref: '#/components/schemas/Mission'
        '400':
          description: The request body or idempotency key is invalid.
        '409':
          description: The idempotency key was already used with a different payload.
  '/missions/{missionId}':
    get:
      operationId: getMission
      summary: Look up a mission and its current preparation attempt
      parameters:
        - name: missionId
          in: path
          required: true
          schema:
            type: string
            format: uuid
      responses:
        '200':
          description: The persisted mission and its current preparation state.
          content:
            application/json:
              schema:
                $ref: '#/components/schemas/Mission'
        '400':
          description: The mission ID is invalid.
        '404':
          description: No mission exists with this ID.
components:
  schemas:
    Mission:
      type: object
      required: [missionId, preparationAttemptId, missionName, fuelUnits, status]
      properties:
        missionId:
          type: string
          format: uuid
        preparationAttemptId:
          type: string
          format: uuid
        missionName:
          type: string
          maxLength: 150
        fuelUnits:
          type: integer
          minimum: 1
        status:
          type: string
          maxLength: 32
          enum: [PENDING, PENDING_RECONCILIATION, RESOURCES_RESERVED, REJECTED]
        reservationResult:
          $ref: '#/components/schemas/ReservationResult'
    ReservationResult:
      type: object
      description: Present once Mission Control records a terminal Logistics result.
      required: [status]
      properties:
        status:
          type: string
          maxLength: 32
          enum: [RESERVED, REJECTED]
        reservationId:
          description: Present for a successful reservation.
          type: string
          format: uuid
        rejectionReason:
          description: Present for a business rejection, such as insufficient fuel.
          type: string
          maxLength: 500
```

#### `contracts/openapi/logistics.yaml`

```yaml
openapi: 3.1.0
info:
  title: ProjectMS Logistics API
  version: 0.1.0
servers:
  - url: http://localhost:8082
paths:
  '/internal/reservation-attempts/{attemptId}':
    put:
      operationId: reserveFuel
      summary: Process or replay a fuel reservation attempt
      description: >-
        The attempt ID is the idempotency identity. The same ID and payload return
        the stored result, including a business rejection. The same ID with a
        different payload returns 409.
      parameters:
        - name: attemptId
          in: path
          description: The preparationAttemptId supplied by Mission Control.
          required: true
          schema:
            type: string
            format: uuid
      requestBody:
        required: true
        content:
          application/json:
            schema:
              type: object
              required: [missionId, fuelSku, quantity]
              properties:
                missionId:
                  type: string
                  format: uuid
                fuelSku:
                  type: string
                  minLength: 1
                  maxLength: 64
                quantity:
                  type: integer
                  minimum: 1
            example:
              missionId: '4bf01f41-4aa3-4f82-a550-58caaefeba06'
              fuelSku: FUEL-UNIT
              quantity: 10
      responses:
        '200':
          description: The persisted reservation result or business rejection.
          content:
            application/json:
              schema:
                $ref: '#/components/schemas/ReservationResult'
        '400':
          description: The attempt ID or request body is invalid.
        '409':
          description: The attempt ID was already used with a different payload.
components:
  schemas:
    ReservationResult:
      type: object
      required: [attemptId, status]
      properties:
        attemptId:
          type: string
          format: uuid
        status:
          type: string
          maxLength: 32
          enum: [RESERVED, REJECTED]
        reservationId:
          description: Present for a successful reservation.
          type: string
          format: uuid
        rejectionReason:
          description: Present for a business rejection, such as insufficient fuel.
          type: string
          maxLength: 500
```

#### Load the contracts in Swagger UI

1. Apply the `processResources` task from [section 3.6](#36-m1-java-dependencies) in both builds. Set `from(...)` to `../../contracts/openapi/mission-control.yaml` for Mission Control and `../../contracts/openapi/logistics.yaml` for Logistics. Both builds copy their respective files to `static/openapi.yaml`.
2. Keep `springdoc.swagger-ui.url` set to `/openapi.yaml` in both application configuration files. Start the services and open <http://localhost:8081/swagger-ui.html> and <http://localhost:8082/swagger-ui.html>. Check that each UI lists the operations from its own contract. The M1 controllers make those operations callable.
3. Keep the two contracts consistent when implementing the controllers. Logistics returns a persisted business rejection as `200` with `status: REJECTED`. A timeout leaves Mission Control's outcome unknown, so Mission Control returns `202` with `status: PENDING_RECONCILIATION` and the mission lookup URI in `Location`.

## 4. M1 — Mission Control + Logistics MVP

**Concepts:** C01, C02, C03, C04 (basic timeout), C06, C08 (correlation IDs in logs), C09, and C11.  
**Milestone outcome:** end-to-end fuel reservation, status lookup, safe replay, and basic tests.

### 4.1 Create the MVP Schemas

```powershell
supabase migration new create_service_schemas
```

Add the following to the file created under `supabase/migrations/`:

```sql
create schema if not exists mission_control;
create schema if not exists logistics;
```

Apply the new migration without deleting local data:

```powershell
supabase migration up
```

In the MVP, initial local authentication uses the default administrative user only to reduce setup effort. Each application points to its own schema, and Flyway creates objects only in that schema. In M6, replace this with dedicated migration and runtime roles that have minimum permissions. Document this limitation in the README and architecture plan.

#### Optional PostgreSQL connection in IntelliJ IDEA

With local Supabase running, open IntelliJ's **Database** tool window and choose **+ → Data Source → PostgreSQL**. Use these settings for the local ProjectMS database. If you changed the port or credentials, use the values from `supabase status`. [IntelliJ PostgreSQL setup](https://www.jetbrains.com/help/idea/postgresql.html)

| Field | Local value |
| --- | --- |
| Name | `ProjectMS Local` |
| Host | `localhost` |
| Port | `15432` |
| Database | `postgres` |
| User | `postgres` |
| Password | `postgres` |
| JDBC URL | `jdbc:postgresql://localhost:15432/postgres` |

Click **Download missing driver files** if prompted, then **Test Connection**. After applying the migration, open the data source's **Schemas** tab and select `mission_control` and `logistics` so both appear in the Database tool window. Use the IDE connection to browse the database and keep using `supabase migration up` to apply the SQL file and record it in Supabase's migration history. [IntelliJ data sources](https://www.jetbrains.com/help/idea/managing-data-sources.html)

#### Verify the schemas in the IDE or Studio

In Studio at <http://localhost:15433>, use the Table Editor's schema dropdown to switch from `public` to `mission_control` or `logistics`. All three are separate schemas within the `postgres` database. The SQL below works in an IntelliJ query console or in Studio's SQL Editor. [PostgreSQL schemas and search path](https://www.postgresql.org/docs/17/ddl-schemas.html)

```sql
select current_schema();

select schema_name
from information_schema.schemata
where schema_name in ('mission_control', 'logistics')
order by schema_name;
```

The first query may return `public`. That is normal for the current IDE or Studio session. Each Spring Boot service sets its own schema through `currentSchema` in its JDBC URL. The second query should return `logistics` and `mission_control`. At this step, the schemas can be empty or contain Flyway's `flyway_schema_history` table if the services have already run. The service migrations in sections 4.2 and 4.3 create the application tables. [Flyway schema history](https://documentation.red-gate.com/flyway/flyway-concepts/migrations/flyway-schema-history-table)

### 4.2 Implement Logistics First

Logistics accepts a reservation attempt ID and a request containing `missionId`, `fuelSku`, and `quantity`. A fresh attempt either deducts inventory and creates one reservation or saves a rejection. A retry with the same ID and fields returns the saved result. A retry with different fields returns `409 Conflict`. [Logistics OpenAPI contract](../../contracts/openapi/logistics.yaml) · [Idempotency keys lesson](lessons/idempotency-key.md)

#### 1. Create the tables

Put this SQL in `services/logistics/src/main/resources/db/migration/V1__create_inventory_and_reservation_attempts.sql`. For this local fresh start, update `V1` directly. If Flyway already ran the previous `V1` on your disposable local database, use the [local reset in section 4.4](#rebuild-the-local-database-from-scratch) before restarting Logistics. Preserve applied versions when working with a shared database. [Flyway lesson](lessons/flyway.md)

```sql
create table logistics.inventory_items (
    sku varchar(64) primary key,
    available_quantity integer not null check (available_quantity >= 0)
);

create table logistics.reservation_attempts (
    attempt_id uuid primary key,
    mission_id uuid not null,
    fuel_sku varchar(64) not null,
    quantity integer not null check (quantity > 0),
    rejection_reason varchar(500)
);

create table logistics.reservations (
    reservation_id uuid primary key default gen_random_uuid(),
    attempt_id uuid not null unique references logistics.reservation_attempts (attempt_id)
);
```

The attempt row preserves the three original request fields for replay. `attempt_id` is unique, so only one transaction can claim an attempt. A successful attempt has one row in `reservations`. PostgreSQL generates that row's `reservation_id` when the `INSERT` omits it. The `attempt_id` still comes from the caller and identifies the operation across retries. A rejected attempt stores its reason in `reservation_attempts`. `mission_id` is an identifier received over HTTP. Logistics owns its tables and has no foreign key into Mission Control's schema. [PostgreSQL UUID generation](https://www.postgresql.org/docs/17/functions-uuid.html)

#### 2. Add the Java packages and result type

Create `domain`, `domain/dto`, `persistence`, and `api` under `services/logistics/src/main/java/dev/projectms/logistics/`. Give each package its own `package-info.java` as in [section 3.5](#35-first-files-to-edit). The `domain/dto/package-info.java` file contains the following annotation and declaration. Use the corresponding package name for the other three files. The annotation on `domain` applies to that package, so `domain.dto` declares its own.

```java
@org.jspecify.annotations.NullMarked
package dev.projectms.logistics.domain.dto;
```

In `domain/dto/ReservationResult.java`, define the output shared by the service and controller. A successful response includes `reservationId`. A rejection includes `rejectionReason`.

```java
package dev.projectms.logistics.domain.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record ReservationResult(
        UUID attemptId,
        Status status,
        @Nullable UUID reservationId,
        @Nullable String rejectionReason) {

    public enum Status { RESERVED, REJECTED }

    public static ReservationResult reserved(UUID attemptId, UUID reservationId) {
        return new ReservationResult(attemptId, Status.RESERVED, reservationId, null);
    }

    public static ReservationResult rejected(UUID attemptId, String reason) {
        return new ReservationResult(attemptId, Status.REJECTED, null, reason);
    }
}
```

#### 3. Write the SQL repository

In `persistence/InventoryRepository.java`, use `JdbcTemplate` for parameterized statements. The `UPDATE` checks the balance and deducts the quantity in one statement. If two attempts compete for the last fuel, PostgreSQL rechecks the condition against the updated balance before the second deduction. The reservation `INSERT` uses `RETURNING` to give Java the database-generated ID in the same statement. [PostgreSQL Read Committed isolation](https://www.postgresql.org/docs/17/transaction-iso.html#XACT-READ-COMMITTED) · [PostgreSQL `INSERT`](https://www.postgresql.org/docs/17/sql-insert.html)

```java
package dev.projectms.logistics.persistence;

import dev.projectms.logistics.domain.dto.ReservationResult;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class InventoryRepository {
    private final JdbcTemplate jdbc;

    public InventoryRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public boolean claimAttempt(UUID attemptId, UUID missionId, String fuelSku, int quantity) {
        return jdbc.update("""
                insert into logistics.reservation_attempts (attempt_id, mission_id, fuel_sku, quantity)
                values (?, ?, ?, ?)
                on conflict (attempt_id) do nothing
                """, attemptId, missionId, fuelSku, quantity) == 1;
    }

    public boolean deductInventory(String fuelSku, int quantity) {
        return jdbc.update("""
                update logistics.inventory_items
                set available_quantity = available_quantity - ?
                where sku = ? and available_quantity >= ?
                """, quantity, fuelSku, quantity) == 1;
    }

    public UUID saveReservation(UUID attemptId) {
        return Objects.requireNonNull(jdbc.queryForObject("""
                insert into logistics.reservations (attempt_id)
                values (?)
                returning reservation_id
                """, UUID.class, attemptId));
    }

    public void saveRejection(UUID attemptId, String reason) {
        jdbc.update("""
                update logistics.reservation_attempts
                set rejection_reason = ?
                where attempt_id = ?
                """, reason, attemptId);
    }

    public StoredAttempt getAttempt(UUID attemptId) {
        return Objects.requireNonNull(jdbc.queryForObject("""
                select a.mission_id, a.fuel_sku, a.quantity, a.rejection_reason, r.reservation_id
                from logistics.reservation_attempts a
                left join logistics.reservations r on r.attempt_id = a.attempt_id
                where a.attempt_id = ?
                """, (row, rowNumber) -> {
            UUID reservationId = row.getObject("reservation_id", UUID.class);
            ReservationResult result = reservationId != null
                    ? ReservationResult.reserved(attemptId, reservationId)
                    : ReservationResult.rejected(attemptId,
                            Objects.requireNonNull(row.getString("rejection_reason")));
            return new StoredAttempt(
                    Objects.requireNonNull(row.getObject("mission_id", UUID.class)),
                    Objects.requireNonNull(row.getString("fuel_sku")),
                    row.getInt("quantity"),
                    result);
        }, attemptId));
    }

    public record StoredAttempt(UUID missionId, String fuelSku, int quantity, ReservationResult result) {}
}
```

#### 4. Reserve fuel in one transaction

In `domain/ReservationService.java`, keep the claim, deduction, and saved outcome in the same transaction. A concurrent insert with the same attempt ID waits for the claiming transaction to finish. If the first transaction commits, the second request reads the saved result in a separate SQL statement. If the first rolls back, the second can claim the attempt. A saved rejection is a normal result and commits with its attempt. [PostgreSQL transaction visibility and conflict handling](https://www.postgresql.org/docs/17/transaction-iso.html#XACT-READ-COMMITTED)

```java
package dev.projectms.logistics.domain;

import dev.projectms.logistics.domain.dto.ReservationResult;
import dev.projectms.logistics.persistence.InventoryRepository;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ReservationService {
    private final InventoryRepository inventory;

    public ReservationService(InventoryRepository inventory) {
        this.inventory = inventory;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ReservationResult reserve(UUID attemptId, UUID missionId, String fuelSku, int quantity) {
        if (!inventory.claimAttempt(attemptId, missionId, fuelSku, quantity)) {
            var saved = inventory.getAttempt(attemptId);
            if (!saved.missionId().equals(missionId)
                    || !saved.fuelSku().equals(fuelSku)
                    || saved.quantity() != quantity) {
                throw new AttemptConflictException();
            }
            return saved.result();
        }

        if (!inventory.deductInventory(fuelSku, quantity)) {
            String reason = "Insufficient inventory for " + fuelSku;
            inventory.saveRejection(attemptId, reason);
            return ReservationResult.rejected(attemptId, reason);
        }

        UUID reservationId = inventory.saveReservation(attemptId);
        return ReservationResult.reserved(attemptId, reservationId);
    }

    public static final class AttemptConflictException extends RuntimeException {}
}
```

A conditional update that changes zero rows means the requested SKU is absent or has insufficient stock. Both cases produce a persisted business rejection in this MVP. If an SQL error occurs after deduction but before saving the reservation, the transaction rolls back the deduction and the attempt together. [PostgreSQL transactions](https://www.postgresql.org/docs/17/tutorial-transactions.html)

#### 5. Expose the endpoint

In `domain/dto/ReservationRequest.java`, create the request DTO. A fuel SKU must contain a value and fit into the 64-character database columns.

```java
package dev.projectms.logistics.domain.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.UUID;

public record ReservationRequest(
        @NotNull UUID missionId,
        @NotBlank @Size(max = 64) String fuelSku,
        @NotNull @Positive Integer quantity) {}
```

In `api/ReservationController.java`, bind and validate the path and body. A boxed `Integer` lets validation distinguish a missing quantity from an explicit zero. A valid business outcome returns `200 OK`, and the handler maps an incompatible replay to `409 Conflict`. [Spring MVC request body validation](https://docs.spring.io/spring-framework/reference/web/webmvc/mvc-controller/ann-methods/requestbody.html)

```java
package dev.projectms.logistics.api;

import dev.projectms.logistics.domain.ReservationService;
import dev.projectms.logistics.domain.dto.ReservationRequest;
import dev.projectms.logistics.domain.dto.ReservationResult;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class ReservationController {
    private final ReservationService reservations;

    public ReservationController(ReservationService reservations) {
        this.reservations = reservations;
    }

    @PutMapping("/internal/reservation-attempts/{attemptId}")
    public ReservationResult reserve(
            @PathVariable("attemptId") UUID attemptId,
            @Valid @RequestBody ReservationRequest request) {
        return reservations.reserve(
                attemptId,
                request.missionId(),
                request.fuelSku(),
                request.quantity());
    }

    @ExceptionHandler(ReservationService.AttemptConflictException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    public void attemptConflict() {}
}
```

#### 6. Seed stock and verify the behavior

Keep the development fixture in `services/logistics/db/seed-logistics.sql`. Run it after Flyway creates the tables, using the command in [section 4.4](#44-run-both-services). On a fresh database it adds 100 units. Running it again leaves the existing balance intact.

```sql
insert into logistics.inventory_items (sku, available_quantity)
values ('FUEL-UNIT', 100)
on conflict (sku) do nothing;
```

With Logistics running, open <http://localhost:8082/swagger-ui.html> and try `PUT /internal/reservation-attempts/{attemptId}`. Generate a UUID for the path and use a body such as this one.

```json
{"missionId":"4bf01f41-4aa3-4f82-a550-58caaefeba06","fuelSku":"FUEL-UNIT","quantity":10}
```

Use the following cases for the manual check and for JUnit integration tests against PostgreSQL. Give each test a fresh SKU with the stated starting balance and generate its own attempt IDs. For the simultaneous cases, start both requests from separate threads before waiting for either result. Query `inventory_items`, `reservation_attempts`, and `reservations` afterward to verify the database state.

| Case | Expected result |
| --- | --- |
| Reserve 10 from a balance of 100 | `200 RESERVED` with the UUID generated by PostgreSQL. Balance becomes 90. One attempt and one reservation are saved. |
| Repeat the same ID and body | The same reservation ID is returned. Balance remains 90. |
| Repeat the same ID with quantity 20 | `409 Conflict`. The stored attempt and balance stay unchanged. |
| Request 110 from a balance of 100, then replay it | Both responses are `200 REJECTED` with the same reason. Balance remains 100. One attempt and zero reservations are saved. |
| Send two simultaneous requests with the same new ID and a quantity of 10 | Both return the same reservation ID. Balance decreases by 10 once. |
| Send two different attempt IDs for 10 units each against a balance of 10 | One reserves and one rejects. The final balance is zero. |
| Omit `quantity` or send zero | `400 Bad Request`. No attempt or reservation is saved. |
| Send a SKU with 65 characters | `400 Bad Request`. No attempt or reservation is saved. |

### 4.3 Implement Mission Control

Mission Control exposes `POST /missions` and `GET /missions/{missionId}`. A mission has a stable preparation attempt ID, which is also the attempt ID sent to Logistics. Replaying a POST with the same idempotency key and payload resumes that attempt if it is pending or returns its saved terminal result. A different payload with the same key returns `409 Conflict`. [Mission Control OpenAPI contract](../../contracts/openapi/mission-control.yaml)

#### 1. Create the tables

Create `services/mission-control/src/main/resources/db/migration/V1__create_missions_and_preparation_attempts.sql` with the following content.

```sql
create table mission_control.missions (
    mission_id uuid primary key default gen_random_uuid(),
    idempotency_key varchar(255) not null unique,
    mission_name varchar(150) not null,
    fuel_units integer not null check (fuel_units > 0),
    check (length(btrim(idempotency_key)) > 0),
    check (length(btrim(mission_name)) > 0)
);

create table mission_control.preparation_attempts (
    preparation_attempt_id uuid primary key default gen_random_uuid(),
    mission_id uuid not null unique
        references mission_control.missions (mission_id) on delete cascade,
    status varchar(32) not null default 'PENDING',
    reservation_id uuid,
    rejection_reason varchar(500),
    check (
        (status in ('PENDING', 'PENDING_RECONCILIATION')
            and reservation_id is null and rejection_reason is null)
        or (status = 'RESOURCES_RESERVED'
            and reservation_id is not null and rejection_reason is null)
        or (status = 'REJECTED'
            and reservation_id is null and rejection_reason is not null)
    )
);
```

The unique idempotency key determines which request creates a mission. The mission stores the original name and fuel quantity so that a replay can compare both values directly. Each mission has at most one preparation attempt in M1. PostgreSQL generates both IDs when the corresponding rows are inserted. The reservation ID refers to a Logistics result received over HTTP. The preparation attempt stores the state and outcome.

Flyway applies this file when Mission Control starts. If an earlier version of `V1` has already been applied to your disposable local database, follow the reset procedure in [section 4.4](#rebuild-the-local-database-from-scratch).

#### 2. Create the Java packages and DTOs

Create the following Java packages under `services/mission-control/src/main/java/dev/projectms/missioncontrol/`. Create their package annotation files so that JSpecify and NullAway apply to each package.

| File | Content |
| --- | --- |
| `api/package-info.java` | `@org.jspecify.annotations.NullMarked` followed by `package dev.projectms.missioncontrol.api;` on a new line |
| `client/package-info.java` | `@org.jspecify.annotations.NullMarked` followed by `package dev.projectms.missioncontrol.client;` on a new line |
| `domain/package-info.java` | `@org.jspecify.annotations.NullMarked` followed by `package dev.projectms.missioncontrol.domain;` on a new line |
| `domain/dto/package-info.java` | `@org.jspecify.annotations.NullMarked` followed by `package dev.projectms.missioncontrol.domain.dto;` on a new line |
| `persistence/package-info.java` | `@org.jspecify.annotations.NullMarked` followed by `package dev.projectms.missioncontrol.persistence;` on a new line |

Create `services/mission-control/src/main/java/dev/projectms/missioncontrol/domain/dto/MissionRequest.java`. The boxed quantity lets request validation detect an omitted value. `@NotBlank` rejects missing or whitespace-only mission names, and the 150-character limit matches the database column.

```java
package dev.projectms.missioncontrol.domain.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

public record MissionRequest(
        @NotBlank @Size(max = 150) String missionName,
        @NotNull @Positive Integer fuelUnits) {}
```

Create `services/mission-control/src/main/java/dev/projectms/missioncontrol/domain/dto/ReservationResult.java`. This is Mission Control's representation of the terminal Logistics result, matching the Mission Control API contract.

```java
package dev.projectms.missioncontrol.domain.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record ReservationResult(
        Status status,
        @Nullable UUID reservationId,
        @Nullable String rejectionReason) {

    public enum Status { RESERVED, REJECTED }
}
```

Create `services/mission-control/src/main/java/dev/projectms/missioncontrol/domain/Mission.java` with the explicit preparation states and the response fields.

```java
package dev.projectms.missioncontrol.domain;

import com.fasterxml.jackson.annotation.JsonInclude;
import dev.projectms.missioncontrol.domain.dto.ReservationResult;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record Mission(
        UUID missionId,
        UUID preparationAttemptId,
        String missionName,
        int fuelUnits,
        Status status,
        @Nullable ReservationResult reservationResult) {

    public enum Status {
        PENDING, PENDING_RECONCILIATION, RESOURCES_RESERVED, REJECTED
    }

    public boolean pending() {
        return status == Status.PENDING || status == Status.PENDING_RECONCILIATION;
    }
}
```

#### 3. Implement persistence

Create `services/mission-control/src/main/java/dev/projectms/missioncontrol/persistence/MissionRepository.java`. Each mutation runs in its own short database transaction. Concurrent requests compete on the unique idempotency key. Only the winning insert creates an attempt. PostgreSQL makes the competing insert wait for the winner, and the next SQL statement can read the committed mission and attempt under Read Committed isolation.

The two outcome updates only affect pending attempts. If two HTTP responses arrive concurrently, a late timeout cannot overwrite a terminal result already saved by another request.

```java
package dev.projectms.missioncontrol.persistence;

import dev.projectms.missioncontrol.domain.Mission;
import dev.projectms.missioncontrol.domain.dto.ReservationResult;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class MissionRepository {
    private static final String SELECT_MISSION = """
            select m.mission_id, m.mission_name, m.fuel_units,
                   a.preparation_attempt_id, a.status,
                   a.reservation_id, a.rejection_reason
            from mission_control.missions m
            join mission_control.preparation_attempts a on a.mission_id = m.mission_id
            """;

    private final JdbcTemplate jdbc;

    public MissionRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Mission createOrLoad(String key, String missionName, int fuelUnits) {
        var inserted = jdbc.query("""
                insert into mission_control.missions (idempotency_key, mission_name, fuel_units)
                values (?, ?, ?)
                on conflict (idempotency_key) do nothing
                returning mission_id
                """, (row, rowNumber) ->
                Objects.requireNonNull(row.getObject("mission_id", UUID.class)),
                key, missionName, fuelUnits);

        if (!inserted.isEmpty()) {
            jdbc.update("""
                    insert into mission_control.preparation_attempts (mission_id)
                    values (?)
                    """, inserted.getFirst());
        }

        return findMission(SELECT_MISSION + " where m.idempotency_key = ?", key)
                .orElseThrow();
    }

    public Optional<Mission> findById(UUID missionId) {
        return findMission(SELECT_MISSION + " where m.mission_id = ?", missionId);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Mission recordResult(UUID missionId, ReservationResult result) {
        Mission.Status status = result.status() == ReservationResult.Status.RESERVED
                ? Mission.Status.RESOURCES_RESERVED : Mission.Status.REJECTED;

        jdbc.update("""
                update mission_control.preparation_attempts
                set status = ?, reservation_id = ?, rejection_reason = ?
                where mission_id = ?
                  and status in ('PENDING', 'PENDING_RECONCILIATION')
                """, status.name(), result.reservationId(), result.rejectionReason(), missionId);

        return findById(missionId).orElseThrow();
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Mission markPendingReconciliation(UUID missionId) {
        jdbc.update("""
                update mission_control.preparation_attempts
                set status = 'PENDING_RECONCILIATION'
                where mission_id = ? and status = 'PENDING'
                """, missionId);

        return findById(missionId).orElseThrow();
    }

    private Optional<Mission> findMission(String sql, Object parameter) {
        return jdbc.query(sql, (row, rowNumber) -> {
            Mission.Status status = Mission.Status.valueOf(Objects.requireNonNull(row.getString("status")));

            @Nullable ReservationResult result = switch (status) {
                case PENDING, PENDING_RECONCILIATION -> null;
                case RESOURCES_RESERVED -> new ReservationResult(
                        ReservationResult.Status.RESERVED,
                        Objects.requireNonNull(row.getObject("reservation_id", UUID.class)),
                        null);
                case REJECTED -> new ReservationResult(
                        ReservationResult.Status.REJECTED, null,
                        Objects.requireNonNull(row.getString("rejection_reason")));
            };

            return new Mission(
                    Objects.requireNonNull(row.getObject("mission_id", UUID.class)),
                    Objects.requireNonNull(row.getObject("preparation_attempt_id", UUID.class)),
                    Objects.requireNonNull(row.getString("mission_name")),
                    row.getInt("fuel_units"),
                    status,
                    result);
        }, parameter).stream().findFirst();
    }
}
```

#### 4. Call Logistics over HTTP

In `services/mission-control/src/main/resources/application.yaml`, keep the existing Logistics base URL and add connection and read timeouts under `projectms.logistics`.

```yaml
projectms:
  logistics:
    base-url: ${LOGISTICS_BASE_URL:http://localhost:8082}
    connect-timeout-ms: 1000
    read-timeout-ms: 3000
```

Create `services/mission-control/src/main/java/dev/projectms/missioncontrol/client/LogisticsClient.java`. The request uses the stable preparation attempt ID in the path. For M1, every mission reserves the SKU `FUEL-UNIT`. An HTTP failure, missing or malformed outcome leaves the reservation outcome unknown. The caller can replay the same operation later.

```java
package dev.projectms.missioncontrol.client;

import dev.projectms.missioncontrol.domain.Mission;
import dev.projectms.missioncontrol.domain.dto.ReservationResult;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Component
public class LogisticsClient {
    private static final Logger log = LoggerFactory.getLogger(LogisticsClient.class);
    private final RestClient restClient;

    public LogisticsClient(
            RestClient.Builder builder,
            @Value("${projectms.logistics.base-url}") String baseUrl,
            @Value("${projectms.logistics.connect-timeout-ms}") int connectTimeout,
            @Value("${projectms.logistics.read-timeout-ms}") int readTimeout) {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(connectTimeout);
        factory.setReadTimeout(readTimeout);
        this.restClient = builder.baseUrl(baseUrl).requestFactory(factory).build();
    }

    public Optional<ReservationResult> reserve(Mission mission) {
        try {
            var reply = restClient.put()
                    .uri("/internal/reservation-attempts/{attemptId}", mission.preparationAttemptId())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new ReservationRequest(mission.missionId(), "FUEL-UNIT", mission.fuelUnits()))
                    .retrieve()
                    .body(ReservationReply.class);

            if (reply == null || !mission.preparationAttemptId().equals(reply.attemptId())) {
                return Optional.empty();
            }
            if (reply.status() == ReservationResult.Status.RESERVED
                    && reply.reservationId() != null && reply.rejectionReason() == null) {
                return Optional.of(new ReservationResult(
                        ReservationResult.Status.RESERVED, reply.reservationId(), null));
            }
            if (reply.status() == ReservationResult.Status.REJECTED
                    && reply.reservationId() == null && reply.rejectionReason() != null) {
                return Optional.of(new ReservationResult(
                        ReservationResult.Status.REJECTED, null, reply.rejectionReason()));
            }
            return Optional.empty();
        } catch (RestClientException ex) {
            log.atWarn()
                    .addKeyValue("missionId", mission.missionId())
                    .addKeyValue("preparationAttemptId", mission.preparationAttemptId())
                    .setCause(ex)
                    .log("Could not confirm Logistics reservation");
            return Optional.empty();
        }
    }

    private record ReservationRequest(UUID missionId, String fuelSku, int quantity) {}

    private record ReservationReply(
            @Nullable UUID attemptId,
            ReservationResult.@Nullable Status status,
            @Nullable UUID reservationId,
            @Nullable String rejectionReason) {}
}
```

The client can receive a success, a business rejection, or an unknown outcome. A timeout can occur after Logistics has committed, so an unknown outcome must be saved as pending reconciliation. The original Logistics attempt ID remains the same on every replay.

#### 5. Coordinate preparation

Create `services/mission-control/src/main/java/dev/projectms/missioncontrol/domain/MissionService.java`. The service performs three separate steps. It commits the mission and preparation attempt through the repository, calls Logistics outside a database transaction, and then records the result in another transaction. A replay of a completed mission returns the stored result immediately.

```java
package dev.projectms.missioncontrol.domain;

import dev.projectms.missioncontrol.client.LogisticsClient;
import dev.projectms.missioncontrol.persistence.MissionRepository;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class MissionService {
    private static final Logger log = LoggerFactory.getLogger(MissionService.class);
    private final MissionRepository missions;
    private final LogisticsClient logistics;

    public MissionService(MissionRepository missions, LogisticsClient logistics) {
        this.missions = missions;
        this.logistics = logistics;
    }

    public Mission createOrResume(String key, String missionName, int fuelUnits) {
        Mission mission = missions.createOrLoad(key, missionName, fuelUnits);

        if (!mission.missionName().equals(missionName) || mission.fuelUnits() != fuelUnits) {
            throw new IdempotencyConflictException();
        }
        if (!mission.pending()) {
            return mission;
        }

        log.atInfo()
                .addKeyValue("missionId", mission.missionId())
                .addKeyValue("preparationAttemptId", mission.preparationAttemptId())
                .log("Preparing mission");

        var result = logistics.reserve(mission);
        if (result.isPresent()) {
            return missions.recordResult(mission.missionId(), result.get());
        }
        return missions.markPendingReconciliation(mission.missionId());
    }

    public Optional<Mission> findById(UUID missionId) {
        return missions.findById(missionId);
    }

    public static final class IdempotencyConflictException extends RuntimeException {}
}
```

The service has no `@Transactional` annotation. Its repository methods are invoked through Spring's transaction proxy, so each transaction finishes before the next operation begins. If Mission Control crashes between the first commit and the HTTP response, the pending mission can be recovered by repeating the original POST. Concurrent replays may both call Logistics using the same attempt ID, and Logistics processes that reservation once.

Add the same structured IDs to Logistics logging in `services/logistics/src/main/java/dev/projectms/logistics/domain/ReservationService.java`. Import `org.slf4j.Logger` and `org.slf4j.LoggerFactory`, add this field inside the class, and place the logging statement at the beginning of the existing `reserve` method.

```java
private static final Logger log = LoggerFactory.getLogger(ReservationService.class);
```

```java
log.atInfo()
        .addKeyValue("missionId", missionId)
        .addKeyValue("preparationAttemptId", attemptId)
        .log("Processing fuel reservation");
```

#### 6. Expose the endpoints

Create `services/mission-control/src/main/java/dev/projectms/missioncontrol/api/MissionController.java`. The POST uses the required idempotency header and validated request. Both terminal outcomes return `201 Created` as specified in the contract. Pending outcomes return `202 Accepted` and a relative `Location` URI. GET returns the stored mission state, including pending states.

Spring MVC returns `400 Bad Request` before executing the method body when the header is missing, blank, or longer than 255 characters. The constraints on the header parameter trigger built-in method validation, which also validates the request body through `@Valid`. [Spring MVC method validation](https://docs.spring.io/spring-framework/reference/web/webmvc/mvc-controller/ann-validation.html)

```java
package dev.projectms.missioncontrol.api;

import dev.projectms.missioncontrol.domain.Mission;
import dev.projectms.missioncontrol.domain.MissionService;
import dev.projectms.missioncontrol.domain.dto.MissionRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class MissionController {
    private final MissionService missions;

    public MissionController(MissionService missions) {
        this.missions = missions;
    }

    @PostMapping("/missions")
    public ResponseEntity<Mission> create(
            @RequestHeader("Idempotency-Key")
            @NotBlank
            @Size(max = 255) String key,
            @Valid @RequestBody MissionRequest request) {
        Mission mission = missions.createOrResume(key, request.missionName(), request.fuelUnits());
        URI location = URI.create("/missions/" + mission.missionId());

        if (mission.pending()) {
            return ResponseEntity.accepted().location(location).body(mission);
        }
        return ResponseEntity.created(location).body(mission);
    }

    @GetMapping("/missions/{missionId}")
    public Mission get(@PathVariable("missionId") UUID missionId) {
        return missions.findById(missionId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    @ExceptionHandler(MissionService.IdempotencyConflictException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    public void idempotencyConflict() {}
}
```

#### 7. Add integration tests for Mission Control

Create `services/mission-control/src/test/java/dev/projectms/missioncontrol/MissionServiceTests.java`. This test uses a disposable PostgreSQL 17 container and replaces Logistics with a mock so you can test Mission Control's persistence and retry logic independently. Configure `PostgresTestConfiguration` as described in [section 4.7](#47-junit-tests-and-mvp-completion). Each test uses its own key and removes only its own mission afterward.

```java
package dev.projectms.missioncontrol;

import dev.projectms.missioncontrol.client.LogisticsClient;
import dev.projectms.missioncontrol.domain.Mission;
import dev.projectms.missioncontrol.domain.MissionService;
import dev.projectms.missioncontrol.domain.dto.ReservationResult;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@SpringBootTest
@Import(PostgresTestConfiguration.class)
class MissionServiceTests {
    @Autowired MissionService missions;
    @Autowired JdbcTemplate jdbc;
    @MockitoBean LogisticsClient logistics;

    private final String key = "test-" + UUID.randomUUID();

    @AfterEach
    void cleanUp() {
        jdbc.update("delete from mission_control.missions where idempotency_key = ?", key);
    }

    @Test
    void concurrentRequestsShareOneMissionAndAttempt() throws Exception {
        var result = new ReservationResult(ReservationResult.Status.RESERVED, UUID.randomUUID(), null);
        when(logistics.reserve(any(Mission.class))).thenReturn(Optional.of(result));

        try (var executor = Executors.newFixedThreadPool(2)) {
            var start = new CountDownLatch(1);
            var first = executor.submit(() -> {
                start.await();
                return missions.createOrResume(key, "Lunar Survey", 10);
            });
            var second = executor.submit(() -> {
                start.await();
                return missions.createOrResume(key, "Lunar Survey", 10);
            });

            start.countDown();
            Mission a = first.get(10, TimeUnit.SECONDS);
            Mission b = second.get(10, TimeUnit.SECONDS);

            assertEquals(a, b);
            assertEquals(Mission.Status.RESOURCES_RESERVED, a.status());
            assertEquals(1, jdbc.queryForObject("""
                    select count(*) from mission_control.missions m
                    join mission_control.preparation_attempts a on a.mission_id = m.mission_id
                    where m.idempotency_key = ?
                    """, Integer.class, key));
        }
    }

    @Test
    void sameKeyWithDifferentPayloadConflicts() {
        var result = new ReservationResult(ReservationResult.Status.REJECTED, null, "Insufficient inventory");
        when(logistics.reserve(any(Mission.class))).thenReturn(Optional.of(result));

        Mission saved = missions.createOrResume(key, "Lunar Survey", 10);
        assertEquals(Mission.Status.REJECTED, saved.status());
        assertEquals(saved, missions.createOrResume(key, "Lunar Survey", 10));
        assertThrows(MissionService.IdempotencyConflictException.class,
                () -> missions.createOrResume(key, "Lunar Survey", 20));
    }

    @Test
    void pendingMissionCanResumeTheSameAttempt() {
        var result = new ReservationResult(ReservationResult.Status.RESERVED, UUID.randomUUID(), null);
        when(logistics.reserve(any(Mission.class)))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(result));

        Mission pending = missions.createOrResume(key, "Lunar Survey", 10);
        assertEquals(Mission.Status.PENDING_RECONCILIATION, pending.status());
        assertEquals(pending, missions.findById(pending.missionId()).orElseThrow());

        Mission resumed = missions.createOrResume(key, "Lunar Survey", 10);
        assertEquals(pending.missionId(), resumed.missionId());
        assertEquals(pending.preparationAttemptId(), resumed.preparationAttemptId());
        assertEquals(Mission.Status.RESOURCES_RESERVED, resumed.status());
        assertEquals(result, resumed.reservationResult());
    }
}
```

Then run the tests from `services/mission-control/`.

```powershell
.\gradlew.bat test
```

#### 8. Verify the complete workflow in Swagger

Follow [section 4.4](#44-run-both-services) to start the two services and seed inventory. Open <http://localhost:8081/swagger-ui.html>, and use `POST /missions` with a fresh `Idempotency-Key` (for example `[guid]::NewGuid().ToString()` in PowerShell) and this request.

```json
{
  "missionName": "Lunar Survey 01",
  "fuelUnits": 10
}
```

Copy the returned `missionId` into `GET /missions/{missionId}`. Repeat with the cases below. Use distinct keys when creating new missions and check inventory before each test.

| Case | Expected result |
| --- | --- |
| Create a mission with sufficient inventory | `201 RESOURCES_RESERVED`, with mission and preparation attempt IDs and a reservation result. The inventory decreases by the requested amount. |
| Repeat the same key and payload | Same mission, preparation attempt and reservation IDs. Inventory does not decrease again. |
| Repeat the key with a different name or fuel quantity | `409 Conflict`. No second mission, attempt or reservation is created. |
| Request more fuel than available with a new key | `201 REJECTED` with a rejection reason. Inventory stays unchanged. |
| Send two concurrent POSTs with the same new key and payload | One mission, one preparation attempt, at most one reservation. Both responses refer to the same IDs. |
| Stop Logistics, then POST with a new key | `202 PENDING_RECONCILIATION` with a `Location` header. GET returns the pending mission. |
| Restart Logistics and repeat that key and payload | The original mission and attempt resume, ending in `201 RESOURCES_RESERVED` or `201 REJECTED`. |
| Omit the key or quantity, use a blank key or name, or send zero fuel units | `400 Bad Request`. No mission is created. |
| Send a key with 256 characters or a name with 151 characters | `400 Bad Request`. No mission is created. |
| GET a valid UUID that does not exist | `404 Not Found`. |

For a timeout after Logistics has already committed, use the fault scenario in [section 4.6](#46-call-the-workflow-from-powershell-alternative). In IntelliJ or Supabase Studio, inspect `mission_control.missions`, `mission_control.preparation_attempts`, `logistics.reservation_attempts`, `logistics.reservations`, and `logistics.inventory_items` to verify the persisted IDs, outcomes and remaining stock.

### 4.4 Run Both Services

Start PostgreSQL and Studio from the repository root using the command in [section 3.4](#34-create-the-local-supabase-project).

For a fresh database, apply the schema migration in [section 4.1](#41-create-the-mvp-schemas). Start Logistics so Flyway creates its tables, load the fixture, and then start Mission Control.

#### Rebuild the local database from scratch

Skip this reset when the service schemas already have the current successful Flyway migrations. Automated tests use disposable PostgreSQL databases in section 4.7, so existing manually created missions and inventory can be preserved.

Stop both Spring Boot processes before resetting. Keep local Supabase running and run the following command from the repository root. This discards the local database contents, including application data and Flyway history, and reapplies the schema migrations in `supabase/migrations/`. [Supabase CLI `db reset`](https://supabase.com/docs/reference/cli/supabase-db-reset)

```powershell
supabase db reset --no-seed
```

After the reset, start Logistics using the steps below so Flyway runs the updated `V1`. Load the Logistics fixture once the tables exist, then start Mission Control. The fixture runs separately because its table is created by Flyway when Logistics starts.

Terminal 1: start Logistics:

```powershell
Set-Location services\logistics
$env:SERVER_PORT = '8082'
$env:DB_URL = 'jdbc:postgresql://localhost:15432/postgres?currentSchema=logistics'
$env:DB_USERNAME = 'postgres'
$env:DB_PASSWORD = 'postgres'
.\gradlew.bat bootRun
```

When the log shows that Logistics Flyway migrations have completed, run the fixture from another PowerShell terminal at the repository root. Use your local database password when `psql` prompts. If you use IntelliJ or Studio instead, connect to the local database and execute the SQL from the same file.

```powershell
psql -h localhost -p 15432 -U postgres -d postgres -v ON_ERROR_STOP=1 -f services/logistics/db/seed-logistics.sql
```

Terminal 2: start Mission Control in another PowerShell window:

```powershell
Set-Location services\mission-control
$env:SERVER_PORT = '8081'
$env:DB_URL = 'jdbc:postgresql://localhost:15432/postgres?currentSchema=mission_control'
$env:DB_USERNAME = 'postgres'
$env:DB_PASSWORD = 'postgres'
$env:LOGISTICS_BASE_URL = 'http://localhost:8082'
.\gradlew.bat bootRun
```

Configure `LOGISTICS_BASE_URL` in `application.yml`, for example with a default of `http://localhost:8082`. Use separate terminals because each service needs its own environment variables.

### 4.5 Use Swagger UI to Call the Services

With both services running, open:

- Mission Control: `http://localhost:8081/swagger-ui.html`
- Logistics: `http://localhost:8082/swagger-ui.html`

In Mission Control's UI, select `POST /missions`, click **Try it out**, fill in `Idempotency-Key` and the JSON body, then execute the request. The response shows the status and `missionId`; then run `GET /missions/{missionId}` to look up the mission. Replaying `POST` with the same key and body demonstrates idempotency; reusing the key with a different body should return `409`. Use Logistics' UI to inspect or test its internal contract directly, while the normal workflow goes through Mission Control.

Swagger UI is a local development tool for exercising APIs, not a product interface. Keep Logistics' internal routes out of public access and disable or protect the documentation outside the local environment when security configuration is added in M6.

### 4.6 Call the Workflow from PowerShell (Alternative)

The OpenAPI contract is authoritative. Example request body:

```powershell
$requestId = [guid]::NewGuid().ToString()
$headers = @{ 'Idempotency-Key' = $requestId }
$body = @{
  missionName = 'Lunar Survey 01'
  fuelUnits = 10
} | ConvertTo-Json

$created = Invoke-RestMethod `
  -Method Post `
  -Uri 'http://localhost:8081/missions' `
  -Headers $headers `
  -ContentType 'application/json' `
  -Body $body

$created
Invoke-RestMethod -Method Get -Uri ("http://localhost:8081/missions/{0}" -f $created.missionId)
```

Replay the same body with the same `Idempotency-Key` and confirm that no second mission or reservation appears. Then send a different body with that key and confirm the `409` conflict.

The [MVP verification script](../../tests/mvp/verify_workflow.py) in [section 4.7](#47-junit-tests-and-mvp-completion) provides a test-only HTTP proxy. It forwards the actual reservation to Logistics, waits for its committed response and delays delivery beyond Mission Control's read timeout. The first POST leaves the mission in `PENDING_RECONCILIATION`. The script queries the pending mission, restarts Mission Control, and replays the same POST with the original key. It checks that Logistics returns the already-persisted reservation and that inventory is deducted only once.

### 4.7 JUnit Tests and MVP Completion

Run automated tests against disposable PostgreSQL 17 instances. Keep Docker Desktop running. Spring Boot Testcontainers starts a fresh database for each database-backed Spring test context and closes the container when the context shuts down. Its service connection supplies both JDBC and Flyway connection details, independently of the connection settings used for the manual Supabase database. Unit and MVC tests use mocks and do not need a database. [Spring Boot Testcontainers](https://docs.spring.io/spring-boot/reference/testing/testcontainers.html) · [Testcontainers PostgreSQL module](https://java.testcontainers.org/modules/databases/postgres/)

Add these test dependencies to both service `build.gradle` files, using the existing Spring Boot dependency platform to manage their versions.

```groovy
testImplementation 'org.springframework.boot:spring-boot-testcontainers'
testImplementation 'org.testcontainers:testcontainers-postgresql'
```

Create `services/mission-control/src/test/java/dev/projectms/missioncontrol/PostgresTestConfiguration.java`.

```java
package dev.projectms.missioncontrol;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.postgresql.PostgreSQLContainer;

@TestConfiguration(proxyBeanMethods = false)
class PostgresTestConfiguration {
  @Bean
  @ServiceConnection
  PostgreSQLContainer postgres() {
    return new PostgreSQLContainer("postgres:17")
      .withDatabaseName("mission_control_test");
  }
}
```

Create the equivalent configuration in `services/logistics/src/test/java/dev/projectms/logistics/PostgresTestConfiguration.java`, using package `dev.projectms.logistics` and database name `logistics_test`. Import each service's configuration with `@Import(PostgresTestConfiguration.class)` in its `@SpringBootTest` classes. Flyway applies the service's migrations to the new database at startup.

From each service directory:

```powershell
.\gradlew.bat test
```

Test types and what they teach:

| Test | MVP example | Concepts |
| --- | --- | --- |
| Unit | Reservation policy and mission transitions without real HTTP/database | C01, C06, C09 |
| MVC/API | Validation, HTTP status, error format, and idempotency header | C03, C09 |
| Repository | Balance and attempt persisted in disposable PostgreSQL | C02, C09 |
| Cross-process integration | Start both services and call Mission Control, which calls Logistics | C03, C06, C08, C11 |

The implemented JUnit suites are in the following files.

- Mission Control — [unit tests](../../services/mission-control/src/test/java/dev/projectms/missioncontrol/domain/MissionServiceUnitTests.java), [MVC tests](../../services/mission-control/src/test/java/dev/projectms/missioncontrol/api/MissionControllerTests.java), [service integration tests](../../services/mission-control/src/test/java/dev/projectms/missioncontrol/MissionServiceTests.java), and [application startup test](../../services/mission-control/src/test/java/dev/projectms/missioncontrol/MissionControlApplicationTests.java).
- Logistics — [unit tests](../../services/logistics/src/test/java/dev/projectms/logistics/domain/ReservationServiceUnitTests.java), [MVC tests](../../services/logistics/src/test/java/dev/projectms/logistics/api/ReservationControllerTests.java), [reservation integration tests](../../services/logistics/src/test/java/dev/projectms/logistics/ReservationServiceIntegrationTests.java), and [application startup test](../../services/logistics/src/test/java/dev/projectms/logistics/LogisticsApplicationTests.java).

To run only database-free unit tests from one service directory, use `./gradlew.bat test --tests '*UnitTests'`.

#### Cross-process MVP verification

Build both runnable application JARs from the repository root, then run the [MVP verification script](../../tests/mvp/verify_workflow.py). The script requires Docker, Python 3 and Java 25.

```powershell
.\services\mission-control\gradlew.bat -p services\mission-control bootJar
.\services\logistics\gradlew.bat -p services\logistics bootJar
python tests/mvp/verify_workflow.py
```

If Java 25 is installed but the default `java` command points to an earlier JDK, pass the path to the Java 25 executable using `--java`. The script starts a separate disposable PostgreSQL instance and both application JARs on available local ports, applies the migrations, seeds inventory, exercises the HTTP endpoints, and verifies persisted data. It simulates an unavailable service and a response delayed after Logistics has committed, including a Mission Control restart before the retry. It then stops the temporary application processes and removes its database container.

Acceptance criteria:

- A mission with sufficient balance creates exactly one reservation and reaches a confirmed state.
- Insufficient balance produces a business rejection without reducing inventory.
- Replaying the same attempt returns the known result without duplicating effects.
- Reusing a key with a different body returns a conflict.
- Two concurrent attempts for the last unit produce at most one reservation.
- Concurrent calls with the same `Idempotency-Key` create one mission/attempt; concurrent calls with the same `attemptId` create at most one reservation.
- A timeout after Logistics commits leaves a queryable pending state; replaying the same operation and restarting Mission Control converge to one reservation and a confirmed state.
- Each application starts, compiles, and runs its tests without building the other service.
- If Logistics is unavailable, the call has a bounded timeout and Mission Control persists a queryable/recoverable state, without an automatic worker yet.
- The create and lookup workflow can be run through local Swagger UI without a custom frontend.

## 5. M2 — Failures, Timeouts, Retries, Concurrency, and Integration Tests

**Concepts:** C04, C06, C07, and C09.

1. Implement a resumable worker for `PENDING_RECONCILIATION` attempts; M1 already supports manually replaying the same operation.
2. Add bounded automatic retries, backoff, and jitter only for transient failures. Replay with the same `preparationAttemptId`; a new identity could duplicate the reservation.
3. Add a Resilience4j circuit breaker programmatically after tests demonstrate timeout/retry behavior. Use `resilience4j-retry` and `resilience4j-circuitbreaker` without an auto-configuration starter; this keeps the exercise independent of compatibility between Spring Boot versions.
4. Extend the existing Testcontainers repository tests from M1 to cover the recovery worker, retry policies, and new persistence scenarios. Reuse the service's PostgreSQL test configuration and isolated Flyway-managed database.
5. Test Logistics being stopped; slow responses; responses delayed after commit; Mission Control restarts; two concurrent reservations; and replay after success and rejection.
6. Measure concurrency and set call/connection limits. Mission/attempt IDs should already appear in logs from M1; evaluate metrics and traces here (C08).

**Acceptance:** repeated failures do not duplicate reservations, pending states can be resumed, the system does not hold threads/database connections indefinitely, and tests do not depend on execution order.

## 6. M3 — Weather Simulator as a Third Service

**Concepts:** C01, C03, C04, and C09.

1. Generate a third independent Spring Boot project using the M0 process; name/package: `weather-simulator` / `dev.projectms.weathersimulator`.
2. Create a `weather` schema in the local database and maintain its own migrations.
3. Create deterministic scenarios by time window: `CLEAR`, `DELAY`, and `UNSAFE`.
4. Expose `GET /internal/weather-windows/{windowId}`. Mission Control queries the weather, records which forecast it used, and then proceeds according to the sequence defined in the roadmap.
5. Simulate delays and unavailability to practice timeouts. Weather does not reserve resources or modify other services' tables.
6. Add tests for the three scenarios, the HTTP contract, and how Mission Control records its decision.

**Acceptance:** scenarios are reproducible; unavailability is distinguishable from unfavorable weather; services have no database dependency on one another.

## 7. M4 — Vehicle Readiness and Saga Compensation

**Concepts:** C02, C04, C05, C06, and C09.

Create this service only if it has its own lifecycle: inspections, expiration dates, and exclusive allocation by time window. A boolean property alone does not justify another service.

1. Generate `vehicle-readiness` as an independent project with its own schema.
2. Persist vehicles, inspections, and allocations; expose an API to allocate and release a vehicle idempotently.
3. Create an orchestrated Saga in Mission Control with persisted states. Each step calls a service and records progress/errors.
4. To exercise compensation, reserve fuel and a vehicle, then deliberately trigger a weather failure. Mission Control calls compensating operations to release the resources.
5. If a reservation/allocation result is unknown because of a timeout, do not compensate yet. Replay the idempotent operation with the same ID until its outcome is known; compensate only resources confirmed as reserved. This prevents a `DELETE` from arriving before a delayed `PUT` and leaving an orphan reservation.
6. Make release idempotent: replaying `DELETE /internal/reservations/{attemptId}` or the equivalent operation must not reverse the reservation twice or add extra inventory.
7. Test failures before and after each service commit, an orchestrator restart, and failure of the compensation itself.

**Acceptance:** the Saga survives a restart; compensations are persisted and repeatable; an unavailable compensation appears as an operational pending state rather than a magical rollback.

> **Term — Saga:** A sequence of local transactions across services, with business compensation actions for failures. It is not a global ACID transaction; each compensation can fail and must be resumable.

## 8. M5 — Kafka, Transactional Outbox, and History Projection

**Concepts:** C03, C06, C08, C09, C10, and an introduction to C14.

Introduce Kafka once there is a useful event consumer. Do not replace HTTP indiscriminately: Mission Control still needs a synchronous response to a reservation request. Kafka initially notifies consumers about confirmed changes and feeds Mission History.

### 8.1 Start the Local Broker

The applications still run on the host and connect to `localhost:9092`:

```powershell
docker run --name mission-kafka --detach --publish 9092:9092 apache/kafka:4.4.0
```

To watch startup, open another terminal; `Ctrl+C` stops only the log stream, not the broker:

```powershell
docker logs --follow mission-kafka
```

The official Apache Kafka image uses standalone KRaft with a default local-startup configuration. Wait for the broker to respond before creating a topic:

```powershell
do {
  docker exec mission-kafka /opt/kafka/bin/kafka-topics.sh --bootstrap-server localhost:9092 --list
  $brokerReady = $LASTEXITCODE -eq 0
  if (-not $brokerReady) { Start-Sleep -Seconds 2 }
} until ($brokerReady)
```

Create a development topic (a single partition and replica are for the local broker only):

```powershell
docker exec mission-kafka /opt/kafka/bin/kafka-topics.sh `
  --bootstrap-server localhost:9092 `
  --create `
  --topic mission-events.v1 `
  --partitions 1 `
  --replication-factor 1
```

Keep the broker running while Mission Control and Mission History use it. The `docker run` command creates the container in the first session; use `docker start mission-kafka` in later sessions. At the end of a learning session, stop the container and remove it if you want to discard the local broker:

```powershell
docker stop mission-kafka
docker rm mission-kafka
```

### 8.2 Add Kafka to the Services

Add the following to Mission Control and Mission History:

```groovy
implementation 'org.springframework.boot:spring-boot-starter-kafka'
testImplementation 'org.springframework.kafka:spring-kafka-test'
```

Let the Spring Boot BOM select the versions. Configure `spring.kafka.bootstrap-servers` through an environment variable; locally, use `localhost:9092`.

1. Define a versioned event such as `MissionPreparedV1` with `eventId`, `missionId`, a monotonic mission version, `occurredAt`, and the state needed by the projection—without publishing unnecessary internal data. Use `missionId` as the Kafka key to keep a mission's events in the same partition.
2. Create an outbox table in the Mission Control schema.
3. In the same local transaction, write the new mission state and the outbox row.
4. Create a relay that publishes pending rows to Kafka; mark them as published after broker confirmation.
5. Create `mission-history` to consume the topic, enforce unique `eventId`, and update its projection in the same local transaction. Commit the Kafka offset only after that database commit. Ignore events whose version has already been applied.
6. Test a crash after the database commit but before publication, repeated publication, consumer restart, replay after persisting the projection but before committing the offset, and out-of-order events.

> **Term — transactional outbox:** A service writes state and a pending event in the same database commit. A relay publishes the event later. This avoids the gap where the database transaction commits but the process crashes before sending the message. Delivery can still be repeated, so consumers must be idempotent.

**Acceptance:** after a restart, events committed in the database reach the consumer; duplicates do not duplicate the projection; history converges and does not become the authority for whether a reservation exists.

## 9. M6 — Security, Health Checks, and Observability

**Concepts:** C02, C08, C09, C11, and C13.

1. Create and version the migration:

```powershell
supabase migration new add_service_database_roles
```

It creates roles without passwords, transfers existing schemas and objects, and grants minimum access. The SQL must match the final table names defined by Flyway migrations:

```sql
do $$ begin
  if not exists (select 1 from pg_roles where rolname = 'mission_control_migrator') then
    create role mission_control_migrator login;
  end if;
  if not exists (select 1 from pg_roles where rolname = 'mission_control_app') then
    create role mission_control_app login;
  end if;
  if not exists (select 1 from pg_roles where rolname = 'logistics_migrator') then
    create role logistics_migrator login;
  end if;
  if not exists (select 1 from pg_roles where rolname = 'logistics_app') then
    create role logistics_app login;
  end if;
end $$;

grant connect on database postgres to mission_control_migrator, mission_control_app,
  logistics_migrator, logistics_app;

alter schema mission_control owner to mission_control_migrator;
alter schema logistics owner to logistics_migrator;

alter table mission_control.missions owner to mission_control_migrator;
alter table mission_control.preparation_attempts owner to mission_control_migrator;
alter table mission_control.flyway_schema_history owner to mission_control_migrator;
alter table logistics.inventory_items owner to logistics_migrator;
alter table logistics.reservation_attempts owner to logistics_migrator;
alter table logistics.reservations owner to logistics_migrator;
alter table logistics.flyway_schema_history owner to logistics_migrator;

revoke all on schema mission_control from logistics_app;
revoke all on schema logistics from mission_control_app;
revoke all on schema public from mission_control_app, logistics_app;
grant usage on schema mission_control to mission_control_app;
grant usage on schema logistics to logistics_app;

grant select, insert, update, delete on all tables in schema mission_control to mission_control_app;
grant select, insert, update, delete on all tables in schema logistics to logistics_app;
revoke all on table mission_control.flyway_schema_history from mission_control_app;
revoke all on table logistics.flyway_schema_history from logistics_app;
grant usage, select, update on all sequences in schema mission_control to mission_control_app;
grant usage, select, update on all sequences in schema logistics to logistics_app;

alter default privileges for role mission_control_migrator in schema mission_control
  grant select, insert, update, delete on tables to mission_control_app;
alter default privileges for role mission_control_migrator in schema mission_control
  grant usage, select, update on sequences to mission_control_app;
alter default privileges for role logistics_migrator in schema logistics
  grant select, insert, update, delete on tables to logistics_app;
alter default privileges for role logistics_migrator in schema logistics
  grant usage, select, update on sequences to logistics_app;
```

2. Apply the migration only to the local stack:

```powershell
supabase migration up
```

3. Generate four local alphanumeric secrets, set the passwords, and save them in `.env.local`. This file must be ignored by Git; a versioned migration must never contain passwords.

```powershell
$mcMigratorPassword = [guid]::NewGuid().ToString('N') + [guid]::NewGuid().ToString('N')
$mcAppPassword = [guid]::NewGuid().ToString('N') + [guid]::NewGuid().ToString('N')
$logisticsMigratorPassword = [guid]::NewGuid().ToString('N') + [guid]::NewGuid().ToString('N')
$logisticsAppPassword = [guid]::NewGuid().ToString('N') + [guid]::NewGuid().ToString('N')

supabase db query "ALTER ROLE mission_control_migrator PASSWORD '$mcMigratorPassword';"
supabase db query "ALTER ROLE mission_control_app PASSWORD '$mcAppPassword';"
supabase db query "ALTER ROLE logistics_migrator PASSWORD '$logisticsMigratorPassword';"
supabase db query "ALTER ROLE logistics_app PASSWORD '$logisticsAppPassword';"

@"
MC_MIGRATOR_PASSWORD=$mcMigratorPassword
MC_APP_PASSWORD=$mcAppPassword
LOGISTICS_MIGRATOR_PASSWORD=$logisticsMigratorPassword
LOGISTICS_APP_PASSWORD=$logisticsAppPassword
"@ | Set-Content -Encoding ascii .env.local
```

If `supabase db reset` is used after M6, check the role status and rerun the four `ALTER ROLE ... PASSWORD` commands using the values in `.env.local` before starting the services.

4. In each application terminal, load only that service's two passwords. Mission Control:

```powershell
$localSecrets = Get-Content ..\..\.env.local -Raw | ConvertFrom-StringData
$env:DB_USERNAME = 'mission_control_app'
$env:DB_PASSWORD = $localSecrets.MC_APP_PASSWORD
$env:DB_MIGRATOR_USERNAME = 'mission_control_migrator'
$env:DB_MIGRATOR_PASSWORD = $localSecrets.MC_MIGRATOR_PASSWORD
```

For Logistics, use `logistics_app`, `LOGISTICS_APP_PASSWORD`, `logistics_migrator`, and `LOGISTICS_MIGRATOR_PASSWORD`. Flyway uses the migration-owner credential for schema changes; normal application queries use the restricted role. Domain IDs use UUIDs; if any migration has created sequences, transfer ownership of those sequences too.
5. The SQL above covers the M1 service pair. Repeat the pattern for each service created in M3–M5, transferring its schema, tables, and `flyway_schema_history` to dedicated roles without granting cross-service privileges.
6. Explicitly test that Logistics cannot read/write `mission_control` and Mission Control cannot modify inventory directly. Revoke unnecessary access to public schemas.
7. Define service-to-service authentication for internal endpoints. Use different secrets per environment and support rotation; do not use Supabase `anon`/`service_role` keys to authenticate Java processes to each other.
8. Add Actuator and expose only the required health/readiness endpoints. Keep Swagger UI useful in the local profile, but disable or protect `/swagger-ui.html`, `/swagger-ui/**`, and `/v3/api-docs/**` outside it. Do not publish every Actuator endpoint without a security decision.
9. Add metrics, OpenTelemetry/Micrometer traces, and trace-context propagation over HTTP and Kafka; C08 began with correlated logs in M1.
10. Add contract tests: the Mission Control consumer validates the Logistics contract, and incompatible changes fail before integration.
11. Review timeouts, retries, and limits as environment-specific external properties.

**Acceptance:** each operation can be traced across services; credentials and internal endpoints are protected; health checks distinguish a live process from a ready dependency; tests detect incompatible contracts.

## 10. M7 — Application Containers, Load, and Scale

**Concepts:** C02, C07, C11, C12, and C15 for comparison only.

1. Create a `Dockerfile` for each Java service, build a small JRE-based image, and copy that service's executable JAR. Do not package all services into one image.
2. Start with this Dockerfile at `services/mission-control/Dockerfile`:

```dockerfile
FROM eclipse-temurin:25-jre
WORKDIR /app
COPY build/libs/mission-control-0.0.1-SNAPSHOT.jar app.jar
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
```

For Logistics, use the same contents in `services/logistics/Dockerfile`, changing the JAR to `logistics-0.0.1-SNAPSHOT.jar` and updating the image name in the commands.

3. Build the JARs and images from each service folder, then return to the root before using Compose:

```powershell
Push-Location services\mission-control
.\gradlew.bat bootJar
docker build -t projectms/mission-control:dev .
Pop-Location

Push-Location services\logistics
.\gradlew.bat bootJar
docker build -t projectms/logistics:dev .
Pop-Location
```

4. Add a root `compose.yaml` for Mission Control, Logistics, Kafka, and History if needed. Application services should use `build.context: ./services/<service-name>`, Kafka should use the official image selected in M5, and database variables should point to `host.docker.internal:15432` while Supabase CLI remains a separate stack.
5. Configure Kafka listeners for host-to-container and container-to-container traffic; `localhost:9092` inside a container points to that container, not the host.
6. Start with `docker compose up --build` and stop with `docker compose down`. Preserve data volumes unless the exercise explicitly calls for a reset.
7. Generate increasing load, measure latency/errors, control reservation concurrency, and observe queues. Set connection/thread limits to avoid saturating the database.
8. Add an API gateway only after observing the cost of accessing many services directly. Record which problem it solves in the exercise.
9. Optional: repeat the exercise with isolated databases per service to compare trade-offs with schema-per-service.

**Acceptance:** each application builds and runs its image independently; failures/saturation have metrics and limits; the gateway does not obscure contract or data ownership.

## 11. M8 — Optional Architecture Extensions

**Concepts:** C14 and C15.

- Compare mission lookup through HTTP composition with the Mission History projection through CQRS.
- Build an event-sourcing proof of concept only to compare reconstruction, versioning, and query costs; do not automatically migrate the primary state.
- Run local Kubernetes manifests or a service mesh after Docker Compose, contracts, metrics, and health checks are understood. They are not prerequisites for learning microservices.

Finish each extension with a recorded decision: which problem it solved, what additional operations it requires, and whether it is worth keeping in the simulator.

## 12. Expected Folder Structure at the End of M1

```text
ProjectMS/
├── README.md
├── .gitignore
├── contracts/
│   └── openapi/
│       ├── mission-control.yaml
│       └── logistics.yaml
├── plans/
│   └── mission-simulator/
│       ├── architecture-and-learning-roadmap.md
│       └── implementation-step-by-step.md
├── scripts/
├── supabase/
│   ├── config.jsonc
│   └── migrations/
│       └── <timestamp>_create_service_schemas.sql
└── services/
    ├── mission-control/
    │   ├── environment/
    │   │   └── .env.example
    │   ├── gradlew.bat
    │   ├── build.gradle
    │   └── src/
    │       ├── main/java/dev/projectms/missioncontrol/...
    │       ├── main/resources/application.yml
    │       ├── main/resources/db/migration/V1__create_missions_and_preparation_attempts.sql
    │       └── test/java/dev/projectms/missioncontrol/...
    └── logistics/
        ├── db/
        │   └── seed-logistics.sql
        ├── environment/
        │   └── .env.example
        ├── gradlew.bat
        ├── build.gradle
        └── src/
            ├── main/java/dev/projectms/logistics/
            │   ├── api/
            │   ├── domain/
            │   │   ├── dto/
            │   │   │   ├── ReservationResult.java
            │   │   │   └── package-info.java
            │   │   ├── ReservationService.java
            │   │   └── package-info.java
            │   └── persistence/
            ├── main/resources/application.yml
            ├── main/resources/db/migration/V1__create_inventory_and_reservation_attempts.sql
            └── test/java/dev/projectms/logistics/...
```

Each application has its own Flyway setup and `flyway_schema_history` table in its corresponding schema. The `supabase/migrations` folder manages only shared local Supabase project structure, such as schemas; do not duplicate service-owned table migrations from Flyway in Supabase CLI migrations.

## 13. Critical Reviews and Recorded Risks

| Risk or trade-off | How the plan addresses it |
|---|---|
| Kafka integration depends on the client and broker versions working together | Use Java 25 LTS and test publishing and consuming against the M5 KRaft broker with the Spring Boot-managed client. |
| One Supabase project has one database; schemas do not provide full isolation | Use two schemas without shared tables in M1; create dedicated roles in M6; optionally use a separate physical database later. |
| Mixing Flyway and Supabase CLI can create confusing migration histories | Flyway owns each service's domain tables; Supabase migrations manage only shared local project structure. |
| A retry after timeout can execute an action twice | Persist a stable ID and idempotency constraint within the service that owns the reservation. |
| A Saga compensation can fail | Persist the Saga state and each compensation; make compensations idempotent and resumable. |
| Kafka introduced too early can hide HTTP/failure learning | Defer Kafka until M5, when a useful consumer and business event exist. |
| Too many services can add distribution without value | Add Weather, Vehicle, and History only when a milestone teaches a specific concept; keep Vehicle conditional. |

## Technical References

- [Eclipse Adoptium — Temurin 25 container images](https://adoptium.net/installation/containers)
- [Eclipse Adoptium — Temurin installation](https://adoptium.net/installation)
- [Docker Desktop — Windows installation](https://docs.docker.com/desktop/setup/install/windows-install/)
- [Spring Boot — 4.2.0 system requirements](https://docs.spring.io/spring-boot/system-requirements.html)
- [Spring Boot — starters and managed dependencies](https://docs.spring.io/spring-boot/4.2-SNAPSHOT/reference/using/build-systems.html)
- [springdoc-openapi — Swagger UI with Spring Boot 4](https://springdoc.org/getting-started.html)
- [springdoc-openapi — configure the UI to use an OpenAPI file](https://springdoc.org/properties.html?from_column=20423)
- [springdoc-openapi — releases and Spring Boot 4.2 compatibility](https://github.com/springdoc/springdoc-openapi/releases)
- [Gradle — 9.9.4 release notes](https://docs.gradle.org/9.9.4/release-notes.html)
- [Gradle — Java compatibility](https://docs.gradle.org/current/userguide/compatibility.html)
- [Gradle — distribution checksums](https://gradle.org/release-checksums/)
- [Gradle — running tests with JUnit Platform](https://docs.gradle.org/current/userguide/java_testing.html)
- [Spring Initializr — API generation](https://github.com/spring-io/start.spring.io/blob/main/USING.adoc)
- [PowerShell — Invoke-WebRequest](https://learn.microsoft.com/en-us/powershell/module/microsoft.powershell.utility/invoke-webrequest?view=powershell-5.1)
- [Supabase — CLI installation and startup](https://supabase.com/docs/guides/local-development/cli/getting-started)
- [Supabase — CLI configuration formats](https://supabase.com/docs/guides/local-development/cli/config-formats)
- [Supabase — local migrations](https://supabase.com/docs/guides/local-development/database-migrations)
- [Supabase CLI — run local SQL with `db query`](https://supabase.com/docs/reference/cli/supabase-db-query)
- [Supabase — PostgreSQL connections and pooler modes](https://supabase.com/docs/guides/database/connecting-to-postgres)
- [Supabase — PostgreSQL roles](https://supabase.com/docs/guides/database/postgres/roles)
- [Apache Kafka — downloads and 4.4.0 release](https://kafka.apache.org/downloads/)
- [Apache Kafka — official Docker image](https://kafka.apache.org/44/getting-started/docker/)
- [Apache Kafka — Java support](https://kafka.apache.org/44/operations/java-version/)
- [NullAway — releases](https://github.com/uber/NullAway/releases)
- [NullAway Gradle plugin — configuration and JSpecify](https://github.com/tbroyer/gradle-nullaway-plugin)
- [Error Prone Gradle plugin](https://plugins.gradle.org/plugin/net.ltgt.errorprone)
- [NullAway Gradle plugin](https://plugins.gradle.org/plugin/net.ltgt.nullaway)
- [Spring Boot — Testcontainers](https://docs.spring.io/spring-boot/reference/testing/testcontainers.html)
- [Resilience4j — Spring Boot 4 starter](https://github.com/resilience4j/resilience4j/tree/master/resilience4j-spring-boot4)
- [Microsoft — data considerations for microservices](https://learn.microsoft.com/en-us/azure/architecture/microservices/design/data-considerations)
- [microservices.io — transactional outbox](https://microservices.io/patterns/data/transactional-outbox.html)
