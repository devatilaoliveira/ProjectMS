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
| C04 | Resilience: timeouts, retries, circuit breakers, and bulkheads | Basic timeouts in M1; bounded retries, circuit breaker, and concurrency limits in M2 |
| C05 | Eventual consistency, Saga, and compensation | Persisted Saga and reservation release in M4 |
| C06 | Idempotency, duplicates, and delivery | Mission key and attempt ID in M1; idempotent consumer in M5 |
| C07 | Fan-out, performance, and backpressure | Chained calls and concurrency in M2/M7 |
| C08 | Logs, metrics, and traces | Correlation IDs in M1; distributed observability in M6 |
| C09 | Unit, integration, and contract testing | JUnit and PostgreSQL Testcontainers from M1; recovery and resilience tests in M2; consumer contract in M6 |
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

**Concepts:** C04 (resilience), C06 (idempotency), C07 (concurrency and backpressure), C08 (correlation and measurement), and C09 (testing).

Mission Control automatically resumes incomplete fuel reservations, limits synchronous retries, stops sending calls when Logistics is unhealthy, and prevents unbounded concurrent calls. The original mission and preparation attempt identities survive process restarts. Logistics continues to own inventory and to enforce idempotency.

M1 already persists a mission before calling Logistics. Its limitation is that a caller must repeat the original POST to recover an unknown result. Imagine the control room receives `202 Accepted` and closes its browser. Logistics may have reserved the fuel, yet Mission Control could remain pending indefinitely. M2 gives Mission Control a durable recovery process that can complete the operation even when no caller returns.

For the theory behind the existing transaction boundaries and reconciliation, revisit [Distributed workflows and the Saga pattern](lessons/distributed-workflows-and-saga.md) and [Idempotency keys](lessons/idempotency-key.md).

### 5.1 Design the recovery workflow

Keep the existing public mission states and HTTP contract. Add internal scheduling information to the preparation attempt.

```mermaid
flowchart TD
    POST["POST /missions"] --> SAVE["Create or load mission + attempt"]
    SAVE --> CHECK{"Terminal result?"}
    CHECK -->|Yes| DONE["Return saved mission"]
    CHECK -->|No| CLAIM["Acquire a short database lease"]
    WORKER["Scheduled recovery worker"] --> DUE["Find one due pending attempt"]
    DUE --> CLAIM
    CLAIM -->|Already leased| PENDING["Return or leave pending"]
    CLAIM -->|Acquired and committed| CALL["Call Logistics with saved attempt ID"]
    CALL -->|Confirmed success or rejection| RESULT["Record terminal result"]
    CALL -->|Transient or deferred failure| RETRY["Persist next retry time"]
    CALL -->|Permanent error or budget exhausted| PAUSE["Persist pending reconciliation, pause automatic work"]
    RETRY --> DUE
    RESULT --> DONE
    classDef mission fill:#E5EEFF,stroke:#1D4ED8,color:#13263E
    classDef remote fill:#DDF5F0,stroke:#087D78,color:#13263E
    classDef waiting fill:#FFF2D7,stroke:#A05C08,color:#13263E
    classDef paused fill:#FFE8E8,stroke:#B63D4A,color:#13263E
    class SAVE,CLAIM,RESULT,DONE mission
    class CALL remote
    class WORKER,DUE,PENDING,RETRY waiting
    class PAUSE paused
```

The same `prepare()` operation handles both the public POST and the background worker. Only a caller that owns a database lease performs a preparation round. A lease is temporary ownership of an unfinished operation. Its token identifies the current worker's claim and expires if that worker crashes. The `preparationAttemptId` remains the business identity sent to Logistics across every round.

| Layer | Responsibility |
| --- | --- |
| `MissionService` | Select the next business action, perform one bounded preparation round, persist the outcome. |
| `MissionRepository` | Store the recovery schedule, obtain leases atomically, and reject stale updates from an older lease. |
| `PreparationRecoveryWorker` | Poll for due work in small sequential batches. |
| `LogisticsClient` | Perform HTTP calls and classify confirmed results and uncertain failures. |
| `LogisticsResilience` | Limit concurrent calls and compose retry and circuit-breaker policies. |
| Logistics | Process or replay the same attempt atomically. |

Three quantities need to stay distinct. An attempt ID identifies the requested reservation. A lease token identifies one temporary ownership of the attempt. A failed round records one group of outbound calls that ended without confirmation.

The public status remains `PENDING_RECONCILIATION` while the outcome is uncertain, including when automatic work is paused. The caller can query the mission and explicitly repeat the same POST. If another thread already holds the lease, the POST returns its current state, potentially `202 Accepted`. A terminal replay returns the persisted result.

### 5.2 Add the recovery fields with Flyway

Create `services/mission-control/src/main/resources/db/migration/V2__add_preparation_recovery.sql`.

```sql
alter table mission_control.preparation_attempts
    add column next_retry_at timestamptz default (now() + interval '5 seconds'),
    add column failed_rounds integer not null default 0 check (failed_rounds >= 0),
    add column last_failure varchar(64),
    add column lease_token uuid,
    add column lease_until timestamptz,
    add constraint preparation_lease_pair check (
        (lease_token is null and lease_until is null)
        or (lease_token is not null and lease_until is not null)
    );

update mission_control.preparation_attempts
set next_retry_at = null
where status in ('RESOURCES_RESERVED', 'REJECTED');

create index preparation_due_idx
    on mission_control.preparation_attempts (next_retry_at, preparation_attempt_id)
    where status in ('PENDING', 'PENDING_RECONCILIATION')
      and next_retry_at is not null;
```

| Field | Role |
| --- | --- |
| `next_retry_at` | The earliest time the worker may claim an attempt. A null value disables automatic recovery for that row. |
| `failed_rounds` | Number of completed preparation rounds that ended without a confirmed result. |
| `last_failure` | A short machine-readable failure code for operational inspection. |
| `lease_token` | Identifies the current claim. |
| `lease_until` | Expiration time for ownership if an application crashes. |

Existing terminal M1 rows receive no recovery schedule. Existing pending rows become eligible after a short grace period. A new mission also receives a five-second grace period, allowing the initiating POST to claim it first. If the POST crashes after the initial commit, the worker can still recover the original `PENDING` row when it becomes due.

The partial index helps PostgreSQL find unfinished scheduled operations. Its query condition excludes terminal and paused rows.

Preserve the applied V1 migration and all existing development data. Flyway applies V2 when Mission Control starts. Logistics has no new migration in M2. Check the history in IntelliJ or Studio using this read-only query.

```sql
select version, description, success
from mission_control.flyway_schema_history
order by installed_rank;

select version, description, success
from logistics.flyway_schema_history
order by installed_rank;
```

Mission Control should have successful V1 and V2 rows. Logistics should still have its successful V1 row. [Flyway migration lesson](lessons/flyway.md) · [PostgreSQL partial indexes](https://www.postgresql.org/docs/17/indexes-partial.html)

### 5.3 Configure bounded calls and distinguish failures

In `services/mission-control/build.gradle`, add the two Resilience4j modules inside the existing `dependencies` block.

```groovy
implementation 'io.github.resilience4j:resilience4j-retry:2.4.0'
implementation 'io.github.resilience4j:resilience4j-circuitbreaker:2.4.0'
```

Keep these modules at the same version. The programmatic configuration below uses the core library and avoids depending on a Spring Boot auto-configuration starter. [Retry 2.4.0](https://central.sonatype.com/artifact/io.github.resilience4j/resilience4j-retry/2.4.0) · [Circuit Breaker 2.4.0](https://central.sonatype.com/artifact/io.github.resilience4j/resilience4j-circuitbreaker/2.4.0)

Replace `services/mission-control/src/main/resources/application.yaml` with the following content. Keep the environment-variable names used in M1.

```yaml
server:
  port: ${SERVER_PORT:8081}
  tomcat:
    threads:
      max: 32
      min-spare: 4
    accept-count: 64
    max-connections: 128

projectms:
  logistics:
    base-url: ${LOGISTICS_BASE_URL:http://localhost:8082}
    connect-timeout-ms: 1000
    read-timeout-ms: 3000
    retry-max-attempts: 3
    retry-base-ms: 200
    max-concurrent-calls: 8
  recovery:
    enabled: true
    poll-delay-ms: 1000
    batch-size: 3
    lease-seconds: 30
    max-failed-rounds: 8

spring:
  application:
    name: mission-control
  datasource:
    url: ${DB_URL:jdbc:postgresql://localhost:15432/postgres?currentSchema=mission_control}
    username: ${DB_USERNAME:postgres}
    password: ${DB_PASSWORD:postgres}
    hikari:
      maximum-pool-size: 10
      connection-timeout: 2000
  flyway:
    default-schema: mission_control
    schemas: mission_control
    user: ${DB_MIGRATOR_USERNAME:${DB_USERNAME:postgres}}
    password: ${DB_MIGRATOR_PASSWORD:${DB_PASSWORD:postgres}}

springdoc:
  swagger-ui:
    url: /openapi.yaml
    disable-swagger-default-url: true

logging:
  structured:
    format:
      console: logstash
```

These are initial learning values. Tune them after observing the workflow.

| Setting | Initial value | Reason |
| --- | ---: | --- |
| Connect timeout | 1 second | Avoid waiting indefinitely for a new connection. |
| Read timeout | 3 seconds | Detect an unavailable or silent responder. |
| Retry maximum attempts | 3 | Includes the first HTTP attempt, so at most two inline retries. |
| Retry base delay | 200 ms | Exponential delay with jitter between inline attempts. |
| Concurrent logical Logistics calls | 8 | Fail fast when all permits are occupied, including calls sleeping between retries. |
| Worker poll delay | 1 second | Wait after the previous poll finishes. |
| Worker batch | 3 | Claim and handle up to three attempts sequentially per poll. |
| Lease duration | 30 seconds | Allow a typical preparation round to finish and recover abandoned claims later. |
| Failed round budget | 8 | Pause automatic work after repeated unconfirmed rounds. |

With the configured backoff, the two inline waits are approximately 100–300 ms and 200–600 ms. For a small response from this controlled service, three attempts may consume roughly 13 seconds if each uses both its connection and read timeouts. Lease expiry leaves room for that typical round. A socket read timeout measures waiting for data, and a response that continuously sends data can exceed that estimate. An HTTP client or proxy in front of Mission Control must use a suitable request deadline, and a stricter end-to-end deadline requires testing cancellation semantics separately. The workflow retains no database transaction while it waits on Logistics. [Spring HTTP client timeout configuration](https://docs.spring.io/spring-framework/docs/7.1.0/javadoc-api/org/springframework/http/client/SimpleClientHttpRequestFactory.html) · [Timeouts, retries, and backoff with jitter](https://aws.amazon.com/builders-library/timeouts-retries-and-backoff-with-jitter/)

#### 1. Represent uncertain outcomes

In M1 an empty `Optional<ReservationResult>` expressed an unknown outcome. A recovery worker also needs to know whether immediate retry, later recovery, or operator investigation is appropriate.

Create `services/mission-control/src/main/java/dev/projectms/missioncontrol/client/LogisticsFailure.java`.

```java
package dev.projectms.missioncontrol.client;

import org.jspecify.annotations.Nullable;

public final class LogisticsFailure extends RuntimeException {
    public enum Kind { TRANSIENT, DEFERRED, PERMANENT }

    private final Kind kind;
    private final String code;
    private final int minimumDelaySeconds;

    public LogisticsFailure(Kind kind, String code, int minimumDelaySeconds,
                            @Nullable Throwable cause) {
        super(code, cause);
        this.kind = kind;
        this.code = code;
        this.minimumDelaySeconds = minimumDelaySeconds;
    }

    public Kind kind() {
        return kind;
    }

    public String code() {
        return code;
    }

    public int minimumDelaySeconds() {
        return minimumDelaySeconds;
    }
}
```

The classification policy is deliberately explicit.

| HTTP or execution outcome | Classification | Action |
| --- | --- | --- |
| Valid HTTP 200 `RESERVED` or `REJECTED` | Confirmed business result | Persist terminal mission state. |
| Connection or read failure, HTTP 408, 500, 502, 503, 504 | `TRANSIENT` | Bounded inline retry, then persist a later recovery round if needed. |
| HTTP 429 or HTTP 503 with `Retry-After` | `DEFERRED` | Schedule a later round, honoring the advertised wait when present. |
| Circuit open or all concurrent-call permits occupied | `DEFERRED` | Persist a later round without calling Logistics immediately. |
| HTTP 400, 409, other unsupported statuses, invalid reply or mismatched attempt ID | `PERMANENT` | Keep the outcome pending and pause automatic recovery for investigation. |

A Logistics `409` indicates an inconsistent reuse of an internal attempt ID. Mission Control must never interpret it as a fuel rejection or generate a new attempt to bypass it. A known business rejection is an HTTP 200 response with a valid `REJECTED` result.

#### 2. Configure retry and the circuit breaker programmatically

Create `services/mission-control/src/main/java/dev/projectms/missioncontrol/client/LogisticsClientConfiguration.java`.

```java
package dev.projectms.missioncontrol.client;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.core.IntervalFunction;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryConfig;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

@Configuration(proxyBeanMethods = false)
class LogisticsClientConfiguration {
    private static final Logger log = LoggerFactory.getLogger(LogisticsClientConfiguration.class);

    @Bean
    RestClient logisticsRestClient(
            RestClient.Builder builder,
            @Value("${projectms.logistics.base-url}") String baseUrl,
            @Value("${projectms.logistics.connect-timeout-ms}") int connectTimeout,
            @Value("${projectms.logistics.read-timeout-ms}") int readTimeout) {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(connectTimeout);
        factory.setReadTimeout(readTimeout);
        return builder.baseUrl(baseUrl).requestFactory(factory).build();
    }

    @Bean
    Retry logisticsRetry(
            @Value("${projectms.logistics.retry-max-attempts}") int maxAttempts,
            @Value("${projectms.logistics.retry-base-ms}") long baseWaitMs) {
        var config = RetryConfig.custom()
                .maxAttempts(maxAttempts)
                .intervalFunction(IntervalFunction.ofExponentialRandomBackoff(baseWaitMs, 2.0, 0.5))
                .retryOnException(ex -> ex instanceof LogisticsFailure failure
                        && failure.kind() == LogisticsFailure.Kind.TRANSIENT)
                .build();

        Retry retry = Retry.of("logistics", config);
        retry.getEventPublisher().onRetry(event -> log.atWarn()
                .addKeyValue("dependency", "logistics")
                .addKeyValue("retryAttempt", event.getNumberOfRetryAttempts())
                .addKeyValue("waitMs", event.getWaitInterval().toMillis())
                .log("Retrying Logistics"));
        return retry;
    }

    @Bean
    CircuitBreaker logisticsCircuitBreaker() {
        var config = CircuitBreakerConfig.custom()
                .slidingWindowSize(6)
                .minimumNumberOfCalls(4)
                .failureRateThreshold(50)
                .slowCallDurationThreshold(Duration.ofSeconds(2))
                .slowCallRateThreshold(75)
                .waitDurationInOpenState(Duration.ofSeconds(10))
                .permittedNumberOfCallsInHalfOpenState(2)
                .ignoreException(ex -> ex instanceof LogisticsFailure failure
                        && failure.kind() != LogisticsFailure.Kind.TRANSIENT)
                .build();

        CircuitBreaker breaker = CircuitBreaker.of("logistics", config);
        breaker.getEventPublisher().onStateTransition(event -> log.atInfo()
                .addKeyValue("dependency", "logistics")
                .addKeyValue("transition", event.getStateTransition().name())
                .log("Logistics circuit changed state"));
        return breaker;
    }
}
```

A **retry** repeats an operation that encountered a recoverable failure. Exponential backoff increases the delay after repeated failures, and jitter distributes those delays so that many clients are less likely to retry simultaneously.

A **circuit breaker** maintains recent outcomes for a dependency. While closed, requests are allowed. Once enough failures or slow calls are observed, it opens and refuses requests for ten seconds. Subsequent calls can move it to half-open, where a limited number of probes decide whether the dependency has recovered. The configuration uses a small six-call window and a minimum of four recorded calls so the transitions are easy to reproduce locally. Legitimate business rejections count as successful HTTP calls. Permanent integration failures and local deferrals are excluded from breaker statistics.

Configure and test the retry policy first, then test the breaker with a retry budget of one in the focused unit tests in section 5.6. A circuit breaker is local to each Mission Control process. The durable PostgreSQL lease handles coordination across instances. [Resilience4j Retry](https://resilience4j.readme.io/docs/retry) · [Resilience4j Circuit Breaker](https://resilience4j.readme.io/docs/circuitbreaker)

#### 3. Bound concurrent remote operations

Create `services/mission-control/src/main/java/dev/projectms/missioncontrol/client/LogisticsResilience.java`.

```java
package dev.projectms.missioncontrol.client;

import dev.projectms.missioncontrol.domain.dto.ReservationResult;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.retry.Retry;
import java.util.concurrent.Semaphore;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
class LogisticsResilience {
    private static final Logger log = LoggerFactory.getLogger(LogisticsResilience.class);
    private final Retry retry;
    private final CircuitBreaker breaker;
    private final Semaphore permits;
    private final int capacity;

    LogisticsResilience(
            @Qualifier("logisticsRetry") Retry retry,
            @Qualifier("logisticsCircuitBreaker") CircuitBreaker breaker,
            @Value("${projectms.logistics.max-concurrent-calls}") int capacity) {
        this.retry = retry;
        this.breaker = breaker;
        this.capacity = capacity;
        this.permits = new Semaphore(capacity);
    }

    ReservationResult execute(Supplier<ReservationResult> call) {
        if (!permits.tryAcquire()) {
            throw new LogisticsFailure(LogisticsFailure.Kind.DEFERRED, "CALL_LIMIT", 1, null);
        }

        try {
            log.atInfo()
                    .addKeyValue("dependency", "logistics")
                    .addKeyValue("activeCalls", capacity - permits.availablePermits())
                    .log("Logistics call admitted");

            var guardedCall = CircuitBreaker.decorateSupplier(breaker, call);
            return Retry.decorateSupplier(retry, guardedCall).get();
        } catch (CallNotPermittedException ex) {
            throw new LogisticsFailure(LogisticsFailure.Kind.DEFERRED, "CIRCUIT_OPEN", 10, ex);
        } finally {
            permits.release();
        }
    }
}
```

The semaphore is a **bulkhead**, limiting the resources one dependency may occupy. Each admitted round uses one permit until all inline retries finish. If no permit is available, the service persists a deferred outcome and releases the HTTP caller. There is no unbounded in-memory queue of outbound work.

The decorator order matters. Each network attempt passes through the circuit breaker because Retry wraps the breaker-protected call. Once the breaker opens, a further retry receives `CallNotPermittedException`, which is outside the configured transient retry predicate. The client then returns a deferred failure to the application service. The circuit breaker limits calls according to observed health, while the semaphore limits concurrency.

#### 4. Replace the HTTP client

Replace `services/mission-control/src/main/java/dev/projectms/missioncontrol/client/LogisticsClient.java` with the following content.

```java
package dev.projectms.missioncontrol.client;

import dev.projectms.missioncontrol.domain.Mission;
import dev.projectms.missioncontrol.domain.dto.ReservationResult;
import java.io.EOFException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

@Component
public class LogisticsClient {
    private final RestClient restClient;
    private final LogisticsResilience resilience;

    public LogisticsClient(@Qualifier("logisticsRestClient") RestClient restClient,
                           LogisticsResilience resilience) {
        this.restClient = restClient;
        this.resilience = resilience;
    }

    public ReservationResult reserve(Mission mission) {
        return resilience.execute(() -> reserveOnce(mission));
    }

    private ReservationResult reserveOnce(Mission mission) {
        try {
            var reply = restClient.put()
                    .uri("/internal/reservation-attempts/{attemptId}", mission.preparationAttemptId())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new ReservationRequest(mission.missionId(), "FUEL-UNIT", mission.fuelUnits()))
                    .retrieve()
                    .body(ReservationReply.class);

            if (reply == null || !mission.preparationAttemptId().equals(reply.attemptId())) {
                throw invalidReply();
            }
            if (reply.status() == ReservationResult.Status.RESERVED
                    && reply.reservationId() != null && reply.rejectionReason() == null) {
                return new ReservationResult(ReservationResult.Status.RESERVED, reply.reservationId(), null);
            }
            if (reply.status() == ReservationResult.Status.REJECTED
                    && reply.reservationId() == null && reply.rejectionReason() != null) {
                return new ReservationResult(ReservationResult.Status.REJECTED, null, reply.rejectionReason());
            }
            throw invalidReply();
        } catch (RestClientResponseException ex) {
            throw classifyStatus(ex);
        } catch (ResourceAccessException ex) {
            throw new LogisticsFailure(LogisticsFailure.Kind.TRANSIENT, "TRANSPORT", 0, ex);
        } catch (RestClientException ex) {
            // RestClient can wrap a socket failure while reading the response.
            if (ex.contains(SocketTimeoutException.class) || ex.contains(SocketException.class)
                    || ex.contains(EOFException.class) || ex.contains(UnknownHostException.class)) {
                throw new LogisticsFailure(LogisticsFailure.Kind.TRANSIENT, "TRANSPORT", 0, ex);
            }
            throw new LogisticsFailure(LogisticsFailure.Kind.PERMANENT, "INVALID_REPLY", 0, ex);
        }
    }

    private LogisticsFailure classifyStatus(RestClientResponseException ex) {
        int status = ex.getStatusCode().value();
        @Nullable HttpHeaders headers = ex.getResponseHeaders();
        String code = "HTTP_" + status;
        if (status == 429 || (status == 503 && headers != null
                && headers.getFirst("Retry-After") != null)) {
            return new LogisticsFailure(LogisticsFailure.Kind.DEFERRED, code, retryAfterSeconds(headers), ex);
        }

        if (status == 408 || status == 500 || status == 502 || status == 503 || status == 504) {
            return new LogisticsFailure(LogisticsFailure.Kind.TRANSIENT, code, 0, ex);
        }
        return new LogisticsFailure(LogisticsFailure.Kind.PERMANENT, code, 0, ex);
    }

    private int retryAfterSeconds(@Nullable HttpHeaders headers) {
        @Nullable String value = headers == null ? null : headers.getFirst("Retry-After");
        if (value == null) {
            return 30;
        }

        long seconds;
        try {
            seconds = Long.parseLong(value.trim());
        } catch (NumberFormatException ex) {
            try {
                Instant retryAt = ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
                seconds = Duration.between(Instant.now(), retryAt).toSeconds() + 1;
            } catch (DateTimeParseException invalidDate) {
                return 30;
            }
        }
        return (int) Math.min(Integer.MAX_VALUE, Math.max(30, seconds));
    }

    private LogisticsFailure invalidReply() {
        return new LogisticsFailure(LogisticsFailure.Kind.PERMANENT, "INVALID_REPLY", 0, null);
    }

    private record ReservationRequest(UUID missionId, String fuelSku, int quantity) {}

    private record ReservationReply(
            @Nullable UUID attemptId,
            ReservationResult.@Nullable Status status,
            @Nullable UUID reservationId,
            @Nullable String rejectionReason) {}
}
```

The client now returns a confirmed `ReservationResult` or throws the classified failure. The retry decorator surrounds the entire single HTTP attempt and reply validation. Every successive call is constructed from the same immutable `Mission` object, so the URL and request body retain the same attempt ID, mission ID, SKU and quantity. `Retry-After` may be a number of seconds or an HTTP date. Deferred responses wait at least the supplied delay, with a 30-second fallback.

### 5.4 Persist claims and resume preparation

#### 1. Define the lease ownership type

Create `services/mission-control/src/main/java/dev/projectms/missioncontrol/domain/PreparationClaim.java`.

```java
package dev.projectms.missioncontrol.domain;

import java.util.UUID;

public record PreparationClaim(Mission mission, UUID token, int failedRounds) {}
```

The token here identifies one short-lived database claim. It is generated separately from the durable preparation attempt ID and is used only inside Mission Control.

#### 2. Extend the Mission Repository

Replace `services/mission-control/src/main/java/dev/projectms/missioncontrol/persistence/MissionRepository.java`.

```java
package dev.projectms.missioncontrol.persistence;

import dev.projectms.missioncontrol.domain.Mission;
import dev.projectms.missioncontrol.domain.PreparationClaim;
import dev.projectms.missioncontrol.domain.dto.ReservationResult;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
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
    private final int leaseSeconds;

    public MissionRepository(JdbcTemplate jdbc,
            @Value("${projectms.recovery.lease-seconds}") int leaseSeconds) {
        this.jdbc = jdbc;
        this.leaseSeconds = leaseSeconds;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, timeout = 5)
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

        return findMission(SELECT_MISSION + " where m.idempotency_key = ?", key).orElseThrow();
    }

    public Optional<Mission> findById(UUID missionId) {
        return findMission(SELECT_MISSION + " where m.mission_id = ?", missionId);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, timeout = 5)
    public Optional<PreparationClaim> claimForMission(UUID missionId) {
        UUID token = UUID.randomUUID();
        return claim("""
                update mission_control.preparation_attempts
                set lease_token = ?, lease_until = clock_timestamp() + (? * interval '1 second')
                where mission_id = ?
                  and status in ('PENDING', 'PENDING_RECONCILIATION')
                  and (lease_until is null or lease_until <= clock_timestamp())
                returning mission_id, lease_token, failed_rounds
                """, token, leaseSeconds, missionId);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, timeout = 5)
    public Optional<PreparationClaim> claimNext() {
        UUID token = UUID.randomUUID();
        return claim("""
                with candidate as (
                    select mission_id
                    from mission_control.preparation_attempts
                    where status in ('PENDING', 'PENDING_RECONCILIATION')
                      and next_retry_at <= clock_timestamp()
                      and (lease_until is null or lease_until <= clock_timestamp())
                    order by next_retry_at, preparation_attempt_id
                    limit 1
                    for update skip locked
                )
                update mission_control.preparation_attempts a
                set lease_token = ?, lease_until = clock_timestamp() + (? * interval '1 second')
                from candidate
                where a.mission_id = candidate.mission_id
                returning a.mission_id, a.lease_token, a.failed_rounds
                """, token, leaseSeconds);
    }

    private Optional<PreparationClaim> claim(String sql, Object... parameters) {
        var claimed = jdbc.query(sql, (row, rowNumber) -> new ClaimRow(
                Objects.requireNonNull(row.getObject("mission_id", UUID.class)),
                Objects.requireNonNull(row.getObject("lease_token", UUID.class)), row.getInt("failed_rounds")), parameters);

        return claimed.stream().findFirst().map(row -> new PreparationClaim(
                findById(row.missionId()).orElseThrow(), row.token(), row.failedRounds()));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, timeout = 5)
    public Mission recordResult(PreparationClaim claim, ReservationResult result) {
        UUID missionId = claim.mission().missionId();
        Mission.Status status = result.status() == ReservationResult.Status.RESERVED
                ? Mission.Status.RESOURCES_RESERVED : Mission.Status.REJECTED;

        jdbc.update("""
                update mission_control.preparation_attempts
                set status = ?, reservation_id = ?, rejection_reason = ?,
                    next_retry_at = null, last_failure = null,
                    lease_token = null, lease_until = null
                where mission_id = ? and lease_token = ?
                  and status in ('PENDING', 'PENDING_RECONCILIATION')
                """, status.name(), result.reservationId(), result.rejectionReason(),
                missionId, claim.token());

        return findById(missionId).orElseThrow();
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, timeout = 5)
    public Mission recordFailure(PreparationClaim claim, String code, @Nullable Integer delaySeconds) {
        UUID missionId = claim.mission().missionId();
        jdbc.update("""
                update mission_control.preparation_attempts
                set status = 'PENDING_RECONCILIATION',
                    failed_rounds = failed_rounds + 1, last_failure = ?,
                    next_retry_at = clock_timestamp() + (cast(? as integer) * interval '1 second'),
                    lease_token = null, lease_until = null
                where mission_id = ? and lease_token = ?
                  and status in ('PENDING', 'PENDING_RECONCILIATION')
                """, code, delaySeconds, missionId, claim.token());

        return findById(missionId).orElseThrow();
    }

    private Optional<Mission> findMission(String sql, Object parameter) {
        return jdbc.query(sql, (row, rowNumber) -> {
            Mission.Status status = Mission.Status.valueOf(Objects.requireNonNull(row.getString("status")));

            @Nullable ReservationResult result = switch (status) {
                case PENDING, PENDING_RECONCILIATION -> null;
                case RESOURCES_RESERVED -> new ReservationResult(
                        ReservationResult.Status.RESERVED,
                        Objects.requireNonNull(row.getObject("reservation_id", UUID.class)), null);
                case REJECTED -> new ReservationResult(
                        ReservationResult.Status.REJECTED, null,
                        Objects.requireNonNull(row.getString("rejection_reason")));
            };

            return new Mission(
                    Objects.requireNonNull(row.getObject("mission_id", UUID.class)),
                    Objects.requireNonNull(row.getObject("preparation_attempt_id", UUID.class)),
                    Objects.requireNonNull(row.getString("mission_name")),
                    row.getInt("fuel_units"), status, result);
        }, parameter).stream().findFirst();
    }

    private record ClaimRow(UUID missionId, UUID token, int failedRounds) {}
}
```

The public POST uses `claimForMission()`, which returns an empty result if a different caller already owns an active lease. The worker uses `claimNext()` to acquire one due attempt. The `FOR UPDATE SKIP LOCKED` query lets multiple workers claim different eligible rows without waiting for an already locked candidate. The claim update and mission lookup commit in one short local transaction. Database time determines lease expiry and whether a scheduled retry is due.

Every result or failure update includes the exact lease token. Suppose worker A loses its lease while waiting for Logistics. Worker B claims the same mission with a new token. Even if worker A later receives a reply, its update cannot overwrite worker B's progress. The method reads and returns the current persisted mission.

A lease reduces duplicate work but cannot guarantee that an old HTTP request has stopped at the instant ownership expires. The unchanged Logistics attempt ID and Logistics' unique attempt constraint supply the business-effect guarantee even if calls overlap after a crash. [PostgreSQL row locking and SKIP LOCKED](https://www.postgresql.org/docs/17/sql-select.html#SQL-FOR-UPDATE-SHARE)

#### 3. Share preparation logic between POST and the worker

Replace `services/mission-control/src/main/java/dev/projectms/missioncontrol/domain/MissionService.java`.

```java
package dev.projectms.missioncontrol.domain;

import dev.projectms.missioncontrol.client.LogisticsClient;
import dev.projectms.missioncontrol.client.LogisticsFailure;
import dev.projectms.missioncontrol.persistence.MissionRepository;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class MissionService {
    private static final Logger log = LoggerFactory.getLogger(MissionService.class);
    private final MissionRepository missions;
    private final LogisticsClient logistics;
    private final int maxFailedRounds;

    public MissionService(MissionRepository missions, LogisticsClient logistics,
            @Value("${projectms.recovery.max-failed-rounds}") int maxFailedRounds) {
        this.missions = missions;
        this.logistics = logistics;
        this.maxFailedRounds = maxFailedRounds;
    }

    public Mission createOrResume(String key, String missionName, int fuelUnits) {
        Mission mission = missions.createOrLoad(key, missionName, fuelUnits);
        if (!mission.missionName().equals(missionName) || mission.fuelUnits() != fuelUnits) {
            throw new IdempotencyConflictException();
        }
        if (!mission.pending()) {
            return mission;
        }

        var claim = missions.claimForMission(mission.missionId());
        return claim.map(this::prepare)
                .orElseGet(() -> missions.findById(mission.missionId()).orElseThrow());
    }

    public boolean recoverNext() {
        var claim = missions.claimNext();
        if (claim.isEmpty()) {
            return false;
        }
        prepare(claim.get());
        return true;
    }

    private Mission prepare(PreparationClaim claim) {
        Mission mission = claim.mission();
        long startedAt = System.nanoTime();
        log.atInfo()
                .addKeyValue("missionId", mission.missionId())
                .addKeyValue("preparationAttemptId", mission.preparationAttemptId())
                .log("Preparing mission");

        try {
            var result = logistics.reserve(mission);
            return missions.recordResult(claim, result);
        } catch (LogisticsFailure failure) {
            @Nullable Integer delay = nextDelay(claim, failure);
            log.atWarn()
                    .addKeyValue("missionId", mission.missionId())
                    .addKeyValue("preparationAttemptId", mission.preparationAttemptId())
                    .addKeyValue("failureCode", failure.code())
                    .addKeyValue("failedRounds", claim.failedRounds() + 1)
                    .addKeyValue("retryDelaySeconds", delay)
                    .log("Reservation outcome remains unknown");
            return missions.recordFailure(claim, failure.code(), delay);
        } finally {
            log.atInfo()
                    .addKeyValue("missionId", mission.missionId())
                    .addKeyValue("preparationAttemptId", mission.preparationAttemptId())
                    .addKeyValue("durationMs", TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt))
                    .log("Preparation round finished");
        }
    }

    private @Nullable Integer nextDelay(PreparationClaim claim, LogisticsFailure failure) {
        if (failure.kind() == LogisticsFailure.Kind.PERMANENT
                || claim.failedRounds() + 1 >= maxFailedRounds) {
            return null;
        }
        int upper = Math.min(60, 2 * (1 << Math.min(claim.failedRounds(), 5)));
        int jitteredDelay = ThreadLocalRandom.current().nextInt(upper / 2, upper + 1);
        return Math.max(jitteredDelay, failure.minimumDelaySeconds());
    }

    public Optional<Mission> findById(UUID missionId) {
        return missions.findById(missionId);
    }

    public static final class IdempotencyConflictException extends RuntimeException {}
}
```

The initial POST commits the mission and attempt, then obtains and commits a short lease. The service calls Logistics outside either database transaction. A successful response or uncertain failure is saved in a new transaction.

The background process calls `recoverNext()`, which obtains a claim and passes it through the same `prepare()` method. Keep the existing `MissionController.java` and `Mission.java`. Their status and response types already express the M2 outcome.

The retry schedule for completed but unconfirmed rounds has exponentially growing upper bounds of 2, 4, 8, 16, 32, and 60 seconds, with a random delay between half and the full upper bound. A deferred failure can specify a longer minimum. The persisted budget counts failed rounds, including a round deferred by the circuit or capacity limit. After eight failed rounds or a permanent integration failure, the mission stays pending with `next_retry_at = null`. A later explicit POST with the original key can still acquire a new lease and try one round after an operator has resolved the problem. It does not reset the accumulated automatic failure budget.

A direct manual replay is allowed before its scheduled background retry, preserving the M1 replay operation. It must still acquire the lease and pass through the same circuit breaker and bulkhead. Monitor aggressive manual producers and enforce caller rate limits as a later operations concern.

Update the POST description in `contracts/openapi/mission-control.yaml` to make the concurrent-response contract explicit.

```yaml
      description: >-
        Replaying the same key and payload returns the existing mission and may
        resume its saved preparation attempt. A concurrent caller can receive
        202 while preparation is in progress. Reusing the key with a different
        payload returns 409. A new key after a rejection creates a new mission.
```

#### 4. Schedule the worker

Create `services/mission-control/src/main/java/dev/projectms/missioncontrol/domain/PreparationRecoveryWorker.java`.

```java
package dev.projectms.missioncontrol.domain;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "projectms.recovery.enabled", havingValue = "true", matchIfMissing = true)
public class PreparationRecoveryWorker {
    private final MissionService missions;
    private final int batchSize;

    public PreparationRecoveryWorker(MissionService missions,
            @Value("${projectms.recovery.batch-size}") int batchSize) {
        this.missions = missions;
        this.batchSize = batchSize;
    }

    @Scheduled(fixedDelayString = "${projectms.recovery.poll-delay-ms}")
    public void recoverPending() {
        for (int i = 0; i < batchSize; i++) {
            if (!missions.recoverNext()) {
                return;
            }
        }
    }
}
```

Replace `services/mission-control/src/main/java/dev/projectms/missioncontrol/MissionControlApplication.java` so Spring enables scheduling.

```java
package dev.projectms.missioncontrol;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class MissionControlApplication {
    public static void main(String[] args) {
        SpringApplication.run(MissionControlApplication.class, args);
    }
}
```

The worker polls with a fixed delay. After one poll finishes, Spring waits the configured delay before the next. It acquires each lease just before processing that mission, so a batch of slow calls cannot cause the later items' leases to expire while waiting in memory. An unexpected process failure can leave a claim in the database, and its expiry makes the attempt eligible again. [Spring task scheduling](https://docs.spring.io/spring-framework/reference/integration/scheduling.html)

Set `projectms.recovery.enabled=false` in a deterministic test context when the test itself controls the recovery step. The actual service enables the worker by default.

### 5.5 Limit database and web resources and observe the workflow

Mission Control's configuration already supplies eight outbound permits, a ten-connection Hikari pool, a two-second connection acquisition timeout, and bounded Tomcat request threads and connection count. The Hikari timeout limits waiting for a connection from the pool. The mutation transaction timeout limits SQL execution within the transactional methods, and the HTTP call occurs after the database connection has been released.

Replace `services/logistics/src/main/resources/application.yaml` with the following content.

```yaml
server:
  port: ${SERVER_PORT:8082}
  tomcat:
    threads:
      max: 32
      min-spare: 4
    accept-count: 64
    max-connections: 128

spring:
  application:
    name: logistics
  datasource:
    url: ${DB_URL:jdbc:postgresql://localhost:15432/postgres?currentSchema=logistics}
    username: ${DB_USERNAME:postgres}
    password: ${DB_PASSWORD:postgres}
    hikari:
      maximum-pool-size: 10
      connection-timeout: 2000
  flyway:
    default-schema: logistics
    schemas: logistics
    user: ${DB_MIGRATOR_USERNAME:${DB_USERNAME:postgres}}
    password: ${DB_MIGRATOR_PASSWORD:${DB_PASSWORD:postgres}}

springdoc:
  swagger-ui:
    url: /openapi.yaml
    disable-swagger-default-url: true

logging:
  structured:
    format:
      console: logstash
```

In `services/logistics/src/main/java/dev/projectms/logistics/domain/ReservationService.java`, update the annotation on `reserve()` to the following.

```java
@Transactional(isolation = Isolation.READ_COMMITTED, timeout = 5)
```

Keep the existing reservation transaction and idempotent SQL. Longer transactions can block other attempts competing for the same stock. A local database error can roll back the attempt and deduction together, and Mission Control can safely retry the same ID.

The values limit different resources. The semaphore limits work directed to a particular dependency. Tomcat limits inbound threads and connections. Hikari limits database connections. The recovery batch bounds the number of items processed per poll. These settings are starting points for the local blocking MVC workload. Measure the behavior before choosing deployment capacity. [Spring Boot application properties](https://docs.spring.io/spring-boot/appendix/application-properties/index.html)

Both services now use JSON structured console logs. Their existing `missionId` and `preparationAttemptId` fields enable log correlation across the HTTP boundary. The new retry, circuit-state, active-call, and duration fields support experiments during M2. Full trace-context propagation and exported metrics remain the operations work of M6. [Spring Boot structured logging](https://docs.spring.io/spring-boot/reference/features/logging.html)

### 5.6 Write the unit and PostgreSQL integration tests

Keep the disposable PostgreSQL 17 Testcontainers configuration from M1. Unit and MVC tests use mocks. Repository and application startup tests continue to use an isolated database, and Flyway applies V1 and V2 within each Mission Control test context. Tests that exercise the worker claim a due row explicitly instead of sleeping until the scheduler wakes up. The full cross-process test in section 5.7 runs the actual scheduled worker.

#### 1. Test the resilience policies without Spring or a database

Create `services/mission-control/src/test/java/dev/projectms/missioncontrol/client/LogisticsResilienceTests.java`.

```java
package dev.projectms.missioncontrol.client;

import dev.projectms.missioncontrol.domain.dto.ReservationResult;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LogisticsResilienceTests {
    private final LogisticsClientConfiguration configuration = new LogisticsClientConfiguration();
    private final ReservationResult result =
            new ReservationResult(ReservationResult.Status.RESERVED, UUID.randomUUID(), null);

    @Test
    void retriesTransientFailureWithinTheConfiguredBudget() {
        var resilience = new LogisticsResilience(configuration.logisticsRetry(3, 10),
                configuration.logisticsCircuitBreaker(), 2);
        var calls = new AtomicInteger();

        assertEquals(result, resilience.execute(() -> {
            if (calls.incrementAndGet() == 1) {
                throw transientFailure();
            }
            return result;
        }));
        assertEquals(2, calls.get());
    }

    @Test
    void permanentFailureIsNeverRetried() {
        var breaker = configuration.logisticsCircuitBreaker();
        var resilience = new LogisticsResilience(configuration.logisticsRetry(3, 10), breaker, 2);
        var calls = new AtomicInteger();

        assertThrows(LogisticsFailure.class, () -> resilience.execute(() -> {
            calls.incrementAndGet();
            throw new LogisticsFailure(LogisticsFailure.Kind.PERMANENT, "HTTP_409", 0, null);
        }));
        assertEquals(1, calls.get());
        assertEquals(0, breaker.getMetrics().getNumberOfFailedCalls());
    }

    @Test
    void repeatedFailuresOpenCircuitAndHealthyProbesCloseIt() {
        var breaker = configuration.logisticsCircuitBreaker();
        var resilience = new LogisticsResilience(configuration.logisticsRetry(1, 10), breaker, 2);
        var calls = new AtomicInteger();

        for (int i = 0; i < 4; i++) {
            assertThrows(LogisticsFailure.class, () -> resilience.execute(() -> {
                calls.incrementAndGet();
                throw transientFailure();
            }));
        }
        assertEquals(CircuitBreaker.State.OPEN, breaker.getState());

        var denied = assertThrows(LogisticsFailure.class, () -> resilience.execute(() -> {
            calls.incrementAndGet();
            return result;
        }));
        assertEquals("CIRCUIT_OPEN", denied.code());
        assertEquals(4, calls.get());

        // Advance the state explicitly so this unit test does not sleep for ten seconds.
        breaker.transitionToHalfOpenState();
        assertEquals(result, resilience.execute(() -> result));
        assertEquals(result, resilience.execute(() -> result));
        assertEquals(CircuitBreaker.State.CLOSED, breaker.getState());
    }

    @Test
    void saturatedBulkheadFailsFastAndReleasesItsPermit() throws Exception {
        var resilience = new LogisticsResilience(configuration.logisticsRetry(1, 10),
                configuration.logisticsCircuitBreaker(), 1);
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);

        try (var executor = Executors.newSingleThreadExecutor()) {
            var first = executor.submit(() -> resilience.execute(() -> {
                entered.countDown();
                try {
                    if (!release.await(5, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("Test call was not released");
                    }
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(ex);
                }
                return result;
            }));

            try {
                assertTrue(entered.await(5, TimeUnit.SECONDS));
                var denied = assertThrows(LogisticsFailure.class, () -> resilience.execute(() -> result));
                assertEquals("CALL_LIMIT", denied.code());
            } finally {
                release.countDown();
            }
            assertEquals(result, first.get(5, TimeUnit.SECONDS));
            assertEquals(result, resilience.execute(() -> result));
        }
    }

    private LogisticsFailure transientFailure() {
        return new LogisticsFailure(LogisticsFailure.Kind.TRANSIENT, "TRANSPORT", 0, null);
    }
}
```

The tests demonstrate retry, permanent-error exclusion, open and half-open breaker states, and a fail-fast bulkhead. The half-open transition is explicit to make the unit test deterministic. The five-second latch bounds the concurrency test and ensures its resources are released.

#### 2. Test the actual HTTP request mapping and failure classification

Create `services/mission-control/src/test/java/dev/projectms/missioncontrol/client/LogisticsClientTests.java`.

```java
package dev.projectms.missioncontrol.client;

import dev.projectms.missioncontrol.domain.Mission;
import dev.projectms.missioncontrol.domain.dto.ReservationResult;
import java.io.IOException;
import java.io.InputStream;
import java.net.SocketTimeoutException;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.client.MockClientHttpResponse;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class LogisticsClientTests {
    private final UUID missionId = UUID.randomUUID();
    private final UUID attemptId = UUID.randomUUID();
    private final Mission mission = new Mission(missionId, attemptId, "Lunar Survey", 10,
            Mission.Status.PENDING, null);
    private final String url = "http://logistics/internal/reservation-attempts/" + attemptId;
    private MockRestServiceServer server;
    private LogisticsClient client;

    @BeforeEach
    void setUp() {
        var builder = RestClient.builder().baseUrl("http://logistics");
        server = MockRestServiceServer.bindTo(builder).build();
        var configuration = new LogisticsClientConfiguration();
        var resilience = new LogisticsResilience(configuration.logisticsRetry(3, 10),
                configuration.logisticsCircuitBreaker(), 2);
        client = new LogisticsClient(builder.build(), resilience);
    }

    @Test
    void retryUsesExactlyTheSameAttemptAndRequestBody() {
        UUID reservationId = UUID.randomUUID();
        String request = """
                {"missionId":"%s","fuelSku":"FUEL-UNIT","quantity":10}
                """.formatted(missionId);

        server.expect(requestTo(url)).andExpect(method(HttpMethod.PUT))
                .andExpect(content().json(request))
                .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));

        server.expect(requestTo(url)).andExpect(method(HttpMethod.PUT))
                .andExpect(content().json(request))
                .andRespond(withSuccess("""
                        {"attemptId":"%s","status":"RESERVED","reservationId":"%s"}
                        """.formatted(attemptId, reservationId), MediaType.APPLICATION_JSON));

        assertEquals(reservationId, client.reserve(mission).reservationId());
        server.verify();
    }

    @Test
    void timeoutWhileReadingResponseIsStillTransient() {
        UUID reservationId = UUID.randomUUID();
        server.expect(requestTo(url)).andRespond(request -> {
            var response = new MockClientHttpResponse(new InputStream() {
                @Override
                public int read() throws IOException {
                    throw new SocketTimeoutException("simulated reply timeout");
                }
            }, HttpStatus.OK);
            response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
            return response;
        });
        server.expect(requestTo(url)).andRespond(withSuccess("""
                {"attemptId":"%s","status":"RESERVED","reservationId":"%s"}
                """.formatted(attemptId, reservationId), MediaType.APPLICATION_JSON));

        assertEquals(reservationId, client.reserve(mission).reservationId());
        server.verify();
    }

    @Test
    void businessRejectionIsAConfirmedOutcome() {
        server.expect(requestTo(url)).andRespond(withSuccess("""
                {"attemptId":"%s","status":"REJECTED","rejectionReason":"Insufficient inventory"}
                """.formatted(attemptId), MediaType.APPLICATION_JSON));

        assertEquals(ReservationResult.Status.REJECTED, client.reserve(mission).status());
        server.verify();
    }

    @Test
    void conflictPausesAutomaticRecovery() {
        server.expect(requestTo(url)).andRespond(withStatus(HttpStatus.CONFLICT));

        var failure = assertThrows(LogisticsFailure.class, () -> client.reserve(mission));
        assertEquals(LogisticsFailure.Kind.PERMANENT, failure.kind());
        assertEquals("HTTP_409", failure.code());
        server.verify();
    }

    @Test
    void rateLimitingIsDeferredWithoutImmediateRetry() {
        server.expect(requestTo(url)).andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS)
                .header("Retry-After", "90"));

        var failure = assertThrows(LogisticsFailure.class, () -> client.reserve(mission));
        assertEquals(LogisticsFailure.Kind.DEFERRED, failure.kind());
        assertEquals(90, failure.minimumDelaySeconds());
        server.verify();
    }

    @Test
    void replyForDifferentAttemptIsUncertainAndMustNotBeRecorded() {
        server.expect(requestTo(url)).andRespond(withSuccess("""
                {"attemptId":"%s","status":"RESERVED","reservationId":"%s"}
                """.formatted(UUID.randomUUID(), UUID.randomUUID()), MediaType.APPLICATION_JSON));

        var failure = assertThrows(LogisticsFailure.class, () -> client.reserve(mission));
        assertEquals("INVALID_REPLY", failure.code());
        assertEquals(LogisticsFailure.Kind.PERMANENT, failure.kind());
        server.verify();
    }
}
```

`MockRestServiceServer` checks the HTTP request URI, verb and JSON without starting Logistics. The first test verifies that a 503 followed by a success uses exactly the same reservation path and payload. The timeout test verifies that a failure while reading the response is also retried, even when Spring wraps the socket exception. The remaining cases verify terminal business rejection, paused conflict, deferred throttling, and mismatched reply detection.

#### 3. Update the Mission Service unit tests for the claim-based API

Replace `services/mission-control/src/test/java/dev/projectms/missioncontrol/domain/MissionServiceUnitTests.java`.

```java
package dev.projectms.missioncontrol.domain;

import dev.projectms.missioncontrol.client.LogisticsClient;
import dev.projectms.missioncontrol.client.LogisticsFailure;
import dev.projectms.missioncontrol.domain.dto.ReservationResult;
import dev.projectms.missioncontrol.persistence.MissionRepository;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MissionServiceUnitTests {
    private static final String KEY = "mission-key";
    private static final String NAME = "Lunar Survey";
    private static final int FUEL_UNITS = 10;

    @Mock MissionRepository missions;
    @Mock LogisticsClient logistics;

    private MissionService service;
    private final UUID missionId = UUID.randomUUID();
    private final UUID attemptId = UUID.randomUUID();
    private final Mission pending = new Mission(missionId, attemptId, NAME, FUEL_UNITS,
            Mission.Status.PENDING, null);
    private final PreparationClaim claim = new PreparationClaim(pending, UUID.randomUUID(), 0);

    @BeforeEach
    void setUp() {
        service = new MissionService(missions, logistics, 8);
    }

    @Test
    void completedMissionReturnsStoredResultWithoutCallingLogisticsAgain() {
        var result = new ReservationResult(ReservationResult.Status.RESERVED, UUID.randomUUID(), null);
        var saved = new Mission(missionId, attemptId, NAME, FUEL_UNITS, Mission.Status.RESOURCES_RESERVED, result);
        when(missions.createOrLoad(KEY, NAME, FUEL_UNITS)).thenReturn(saved);

        assertEquals(saved, service.createOrResume(KEY, NAME, FUEL_UNITS));
        verifyNoInteractions(logistics);
    }

    @Test
    void sameKeyWithDifferentRequestConflictsBeforeCallingLogistics() {
        when(missions.createOrLoad(KEY, NAME, 20)).thenReturn(pending);
        when(missions.createOrLoad(KEY, "Other mission", FUEL_UNITS)).thenReturn(pending);

        assertThrows(MissionService.IdempotencyConflictException.class,
                () -> service.createOrResume(KEY, NAME, 20));
        assertThrows(MissionService.IdempotencyConflictException.class,
                () -> service.createOrResume(KEY, "Other mission", FUEL_UNITS));
        verifyNoInteractions(logistics);
    }

    @Test
    void concurrentCallerReturnsCurrentStateWhenLeaseIsAlreadyOwned() {
        when(missions.createOrLoad(KEY, NAME, FUEL_UNITS)).thenReturn(pending);
        when(missions.claimForMission(missionId)).thenReturn(Optional.empty());
        when(missions.findById(missionId)).thenReturn(Optional.of(pending));

        assertEquals(pending, service.createOrResume(KEY, NAME, FUEL_UNITS));
        verifyNoInteractions(logistics);
    }

    @Test
    void knownBusinessRejectionIsRecordedAsTerminal() {
        var result = new ReservationResult(ReservationResult.Status.REJECTED, null, "Insufficient inventory");
        var rejected = new Mission(missionId, attemptId, NAME, FUEL_UNITS, Mission.Status.REJECTED, result);
        when(missions.createOrLoad(KEY, NAME, FUEL_UNITS)).thenReturn(pending);
        when(missions.claimForMission(missionId)).thenReturn(Optional.of(claim));
        when(logistics.reserve(pending)).thenReturn(result);
        when(missions.recordResult(claim, result)).thenReturn(rejected);

        assertEquals(rejected, service.createOrResume(KEY, NAME, FUEL_UNITS));
    }

    @Test
    void transientFailureSchedulesReconciliation() {
        var reconciling = new Mission(missionId, attemptId, NAME, FUEL_UNITS,
                Mission.Status.PENDING_RECONCILIATION, null);
        when(missions.createOrLoad(KEY, NAME, FUEL_UNITS)).thenReturn(pending);
        when(missions.claimForMission(missionId)).thenReturn(Optional.of(claim));
        when(logistics.reserve(pending))
                .thenThrow(new LogisticsFailure(LogisticsFailure.Kind.TRANSIENT, "TRANSPORT", 0, null));
        when(missions.recordFailure(eq(claim), eq("TRANSPORT"), anyInt())).thenReturn(reconciling);

        assertEquals(reconciling, service.createOrResume(KEY, NAME, FUEL_UNITS));
    }

    @Test
    void permanentFailurePausesAutomaticRecovery() {
        var reconciling = new Mission(missionId, attemptId, NAME, FUEL_UNITS,
                Mission.Status.PENDING_RECONCILIATION, null);
        when(missions.createOrLoad(KEY, NAME, FUEL_UNITS)).thenReturn(pending);
        when(missions.claimForMission(missionId)).thenReturn(Optional.of(claim));
        when(logistics.reserve(pending))
                .thenThrow(new LogisticsFailure(LogisticsFailure.Kind.PERMANENT, "HTTP_409", 0, null));
        when(missions.recordFailure(claim, "HTTP_409", null)).thenReturn(reconciling);

        assertEquals(reconciling, service.createOrResume(KEY, NAME, FUEL_UNITS));
    }
}
```

#### 4. Test the worker's bounded polling loop

Create `services/mission-control/src/test/java/dev/projectms/missioncontrol/domain/PreparationRecoveryWorkerTests.java`.

```java
package dev.projectms.missioncontrol.domain;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PreparationRecoveryWorkerTests {
    @Mock MissionService missions;

    @Test
    void stopsWhenThereAreNoDueAttempts() {
        when(missions.recoverNext()).thenReturn(true, false);
        new PreparationRecoveryWorker(missions, 3).recoverPending();
        verify(missions, times(2)).recoverNext();
    }

    @Test
    void limitsTheNumberOfClaimsPerPoll() {
        when(missions.recoverNext()).thenReturn(true);
        new PreparationRecoveryWorker(missions, 3).recoverPending();
        verify(missions, times(3)).recoverNext();
    }
}
```

#### 5. Exercise persistence, ownership, and recovery against PostgreSQL

Replace `services/mission-control/src/test/java/dev/projectms/missioncontrol/MissionServiceTests.java`.

```java
package dev.projectms.missioncontrol;

import dev.projectms.missioncontrol.client.LogisticsClient;
import dev.projectms.missioncontrol.client.LogisticsFailure;
import dev.projectms.missioncontrol.domain.Mission;
import dev.projectms.missioncontrol.domain.MissionService;
import dev.projectms.missioncontrol.domain.dto.ReservationResult;
import dev.projectms.missioncontrol.persistence.MissionRepository;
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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SpringBootTest(properties = "projectms.recovery.enabled=false")
@Import(PostgresTestConfiguration.class)
class MissionServiceTests {
    @Autowired MissionService missions;
    @Autowired MissionRepository repository;
    @Autowired JdbcTemplate jdbc;
    @MockitoBean LogisticsClient logistics;

    private final String key = "test-" + UUID.randomUUID();
    private final ReservationResult reserved =
            new ReservationResult(ReservationResult.Status.RESERVED, UUID.randomUUID(), null);

    @AfterEach
    void cleanUp() {
        jdbc.update("delete from mission_control.missions where idempotency_key = ?", key);
    }

    @Test
    void concurrentRequestsShareOneMissionAndOneRemoteCall() throws Exception {
        when(logistics.reserve(any(Mission.class))).thenReturn(reserved);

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

            assertEquals(a.missionId(), b.missionId());
            assertEquals(a.preparationAttemptId(), b.preparationAttemptId());
            assertEquals(Mission.Status.RESOURCES_RESERVED,
                    missions.findById(a.missionId()).orElseThrow().status());

            assertEquals(1, jdbc.queryForObject("""
                    select count(*) from mission_control.missions m
                    join mission_control.preparation_attempts a on a.mission_id = m.mission_id
                    where m.idempotency_key = ?
                    """, Integer.class, key));
            verify(logistics, times(1)).reserve(any(Mission.class));
        }
    }

    @Test
    void sameKeyWithDifferentPayloadConflicts() {
        var rejected = new ReservationResult(ReservationResult.Status.REJECTED, null, "Insufficient inventory");
        when(logistics.reserve(any(Mission.class))).thenReturn(rejected);

        Mission saved = missions.createOrResume(key, "Lunar Survey", 10);
        assertEquals(Mission.Status.REJECTED, saved.status());
        assertEquals(saved, missions.createOrResume(key, "Lunar Survey", 10));
        assertThrows(MissionService.IdempotencyConflictException.class,
                () -> missions.createOrResume(key, "Lunar Survey", 20));
        verify(logistics, times(1)).reserve(any(Mission.class));
    }

    @Test
    void manualReplayResumesTheSameAttempt() {
        when(logistics.reserve(any(Mission.class))).thenThrow(transientFailure()).thenReturn(reserved);

        Mission pending = missions.createOrResume(key, "Lunar Survey", 10);
        assertEquals(Mission.Status.PENDING_RECONCILIATION, pending.status());
        assertEquals(pending, missions.findById(pending.missionId()).orElseThrow());

        assertRecovered(pending, missions.createOrResume(key, "Lunar Survey", 10));
    }

    @Test
    void workerResumesDuePendingReconciliationWithoutAnotherPost() {
        when(logistics.reserve(any(Mission.class))).thenThrow(transientFailure()).thenReturn(reserved);

        Mission pending = missions.createOrResume(key, "Lunar Survey", 10);
        makeDue(pending.missionId());
        assertTrue(missions.recoverNext());

        assertRecovered(pending, missions.findById(pending.missionId()).orElseThrow());
        assertFalse(missions.recoverNext());
    }

    @Test
    void workerAlsoRecoversIntentCommittedBeforeTheFirstHttpCall() {
        Mission pending = repository.createOrLoad(key, "Lunar Survey", 10);
        makeDue(pending.missionId());
        when(logistics.reserve(pending)).thenReturn(reserved);

        assertTrue(missions.recoverNext());
        assertRecovered(pending, repository.findById(pending.missionId()).orElseThrow());
    }

    @Test
    void expiredLeaseCanBeClaimedAgainAndStaleWritesAreIgnored() {
        Mission pending = repository.createOrLoad(key, "Lunar Survey", 10);
        var first = repository.claimForMission(pending.missionId()).orElseThrow();
        assertTrue(repository.claimForMission(pending.missionId()).isEmpty());

        jdbc.update("""
                update mission_control.preparation_attempts
                set lease_until = clock_timestamp() - interval '1 second',
                    next_retry_at = clock_timestamp() - interval '1 second'
                where mission_id = ?
                """, pending.missionId());

        var current = repository.claimNext().orElseThrow();
        assertNotEquals(first.token(), current.token());
        assertEquals(first.mission().preparationAttemptId(), current.mission().preparationAttemptId());

        assertEquals(pending, repository.recordFailure(first, "TRANSPORT", 1));
        assertEquals(current.token(), jdbc.queryForObject("""
                select lease_token from mission_control.preparation_attempts where mission_id = ?
                """, UUID.class, pending.missionId()));

        Mission confirmed = repository.recordResult(current, reserved);
        assertRecovered(pending, confirmed);
        assertEquals(confirmed, repository.recordFailure(first, "TRANSPORT", 1));
    }

    @Test
    void permanentFailurePausesWorkerButManualReplayRemainsPossible() {
        when(logistics.reserve(any(Mission.class)))
                .thenThrow(new LogisticsFailure(LogisticsFailure.Kind.PERMANENT, "HTTP_409", 0, null))
                .thenReturn(reserved);

        Mission pending = missions.createOrResume(key, "Lunar Survey", 10);
        assertEquals(Mission.Status.PENDING_RECONCILIATION, pending.status());
        assertTrue(paused(pending.missionId()));
        assertFalse(missions.recoverNext());
        assertRecovered(pending, missions.createOrResume(key, "Lunar Survey", 10));
    }

    @Test
    void exhaustedRecoveryBudgetRemainsPendingAndPausesAutomaticWork() {
        Mission pending = repository.createOrLoad(key, "Lunar Survey", 10);
        jdbc.update("""
                update mission_control.preparation_attempts
                set failed_rounds = 7, next_retry_at = clock_timestamp() - interval '1 second'
                where mission_id = ?
                """, pending.missionId());
        when(logistics.reserve(any(Mission.class))).thenThrow(transientFailure());

        assertTrue(missions.recoverNext());
        assertEquals(Mission.Status.PENDING_RECONCILIATION,
                repository.findById(pending.missionId()).orElseThrow().status());
        assertTrue(paused(pending.missionId()));
        assertFalse(missions.recoverNext());
    }

    private void assertRecovered(Mission pending, Mission recovered) {
        assertEquals(pending.missionId(), recovered.missionId());
        assertEquals(pending.preparationAttemptId(), recovered.preparationAttemptId());
        assertEquals(Mission.Status.RESOURCES_RESERVED, recovered.status());
        assertEquals(reserved, recovered.reservationResult());
    }

    private void makeDue(UUID missionId) {
        jdbc.update("""
                update mission_control.preparation_attempts
                set next_retry_at = clock_timestamp() - interval '1 second'
                where mission_id = ?
                """, missionId);
    }

    private boolean paused(UUID missionId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select next_retry_at is null from mission_control.preparation_attempts where mission_id = ?
                """, Boolean.class, missionId));
    }

    private LogisticsFailure transientFailure() {
        return new LogisticsFailure(LogisticsFailure.Kind.TRANSIENT, "TRANSPORT", 0, null);
    }
}
```

The scheduled worker is disabled in this test context, and `recoverNext()` is called deliberately. A test makes its own attempt due or expired with SQL, so no wall-clock waiting or shared execution order is required. The concurrent POST test checks identical mission and attempt IDs plus one actual client call. A concurrent response can legitimately return a pending mission before the owning caller records the terminal outcome.

In `services/mission-control/src/test/java/dev/projectms/missioncontrol/MissionControlApplicationTests.java`, use the following annotations and retain the existing `contextLoads()` test.

```java
@SpringBootTest(properties = "projectms.recovery.enabled=false")
@Import(PostgresTestConfiguration.class)
class MissionControlApplicationTests {
    @Test
    void contextLoads() {
    }
}
```

The existing Mission Control MVC tests and all Logistics tests from M1 remain applicable. From the corresponding service directories, run the focused client tests and then both complete JUnit suites.

```powershell
.\gradlew.bat test --tests '*LogisticsResilienceTests' --tests '*LogisticsClientTests'
.\gradlew.bat test
```

Run the first command in Mission Control. Run the second command independently in each service.

### 5.7 Extend the end-to-end verification for automatic recovery

The M1 script `tests/mvp/verify_workflow.py` already starts both runnable JARs, a disposable PostgreSQL container, and a test-only delay proxy. Extend it to exercise the real M2 worker and inline retry. The following edits are in the order they appear in the existing script. Keep the rest of the script, including its cleanup and all M1 validation and resource-ownership checks.

#### Make the isolated service launcher configurable

Replace this block in `tests/mvp/verify_workflow.py`.

```python
def start_service(java, jar, port, db_port, schema, log_path, logistics_url=None):
```

With the following.

```python
def start_service(java, jar, port, db_port, schema, log_path, logistics_url=None,
                  *, recovery_enabled=False, retry_attempts=1):
```

#### Pass explicit recovery and retry settings to the test process

Replace this block in `tests/mvp/verify_workflow.py`.

```python
    if logistics_url:
        args.extend([f"--projectms.logistics.base-url={logistics_url}",
                     "--projectms.logistics.connect-timeout-ms=1000",
                     "--projectms.logistics.read-timeout-ms=3000"])
```

With the following.

```python
    if logistics_url:
        args.extend([f"--projectms.logistics.base-url={logistics_url}",
                     "--projectms.logistics.connect-timeout-ms=1000",
                     "--projectms.logistics.read-timeout-ms=3000",
                     f"--projectms.logistics.retry-max-attempts={retry_attempts}",
                     f"--projectms.recovery.enabled={str(recovery_enabled).lower()}"])
```

#### Validate both migrations

Replace this block in `tests/mvp/verify_workflow.py`.

```python
            for schema in ("mission_control", "logistics"):
                check(sql(container_name, f"select version from {schema}.flyway_schema_history where success") == "1",
                      f"Expected V1 applied in {schema}")
            print("PASS: both services start independently, apply Flyway V1, and serve Swagger/OpenAPI")
```

With the following.

```python
            for schema, expected in (("mission_control", ["1", "2"]), ("logistics", ["1"])):
                versions = sql(container_name, f"""
                    select version from {schema}.flyway_schema_history
                    where success and version is not null order by installed_rank
                    """).splitlines()
                check(versions == expected, f"Unexpected migrations in {schema}: {versions}")
            print("PASS: both services start, migrate, and serve Swagger/OpenAPI")
```

#### Add bounded GET polling

Replace this block in `tests/mvp/verify_workflow.py`.

```python
            def get_mission(mission_id):
                return expect(request("GET", f"{mission_url}/missions/{mission_id}"), 200)
```

With the following.

```python
            def get_mission(mission_id):
                return expect(request("GET", f"{mission_url}/missions/{mission_id}"), 200)

            def wait_for_terminal(mission_id):
                wait_until_ready(
                    lambda: get_mission(mission_id)["status"] in ("RESOURCES_RESERVED", "REJECTED"),
                    f"mission {mission_id} to reach a terminal state", timeout=40,
                )
                return get_mission(mission_id)
```

#### Allow the concurrent API caller to receive its pending state

Replace this block in `tests/mvp/verify_workflow.py`.

```python
            a, b = concurrent_calls(lambda: post(concurrent_key), lambda: post(concurrent_key))
            a, b = expect(a, 201), expect(b, 201)
            check(a == b and a["status"] == "RESOURCES_RESERVED" and stock() == 80 and mission_count() == 3,
                  "Concurrent replays did not converge")
            check(bool(reservation_for(a["preparationAttemptId"])), "No reservation for concurrent mission")
```

With the following.

```python
            a, b = concurrent_calls(lambda: post(concurrent_key), lambda: post(concurrent_key))
            check(a[0] in (201, 202) and b[0] in (201, 202), "Unexpected concurrent POST status")
            first, second = a[2], b[2]
            check(first["missionId"] == second["missionId"]
                  and first["preparationAttemptId"] == second["preparationAttemptId"],
                  "Concurrent POSTs used different identities")
            saved = wait_for_terminal(first["missionId"])
            check(saved["status"] == "RESOURCES_RESERVED" and stock() == 80 and mission_count() == 3,
                  "Concurrent replays did not converge")
            check(bool(reservation_for(saved["preparationAttemptId"])), "No reservation for concurrent mission")
```

#### Enable the worker for the stopped-Logistics scenario

Replace this block in `tests/mvp/verify_workflow.py`.

```python
            stop_service(logistics_process)
            logistics_process = None
            unavailable_key = str(uuid.uuid4())
```

With the following.

```python
            stop_service(mission_process)
            mission_process = start_service(java, mission_jar, mission_port, db_port, "mission_control",
                                             logs / "mission-worker.log", logistics_url, recovery_enabled=True)
            stop_service(logistics_process)
            logistics_process = None
            unavailable_key = str(uuid.uuid4())
```

#### Wait for automatic recovery after Logistics restarts

Replace this block in `tests/mvp/verify_workflow.py`.

```python
            recovered = expect(post(unavailable_key), 201)
```

With the following.

```python
            recovered = wait_for_terminal(pending["missionId"])
```

#### Verify that Mission Control resumes after a lost reply and restart

Replace this block in `tests/mvp/verify_workflow.py`.

```python
            mission_process = start_service(java, mission_jar, mission_port, db_port, "mission_control",
                                             logs / "mission-restarted.log", logistics_url)
            recovered = expect(post(lost_reply_key), 201)
```

With the following.

```python
            mission_process = start_service(java, mission_jar, mission_port, db_port, "mission_control",
                                             logs / "mission-restarted.log", logistics_url, recovery_enabled=True)
            recovered = wait_for_terminal(pending["missionId"])
```

#### Verify an inline retry and a bounded burst

Replace this block in `tests/mvp/verify_workflow.py`.

```python
            print("All MVP cross-process checks passed.")
```

With the following.

```python
            stop_service(mission_process)
            mission_process = None
            with DelayedReplyProxy(logistics_url) as proxy:
                mission_process = start_service(java, mission_jar, mission_port, db_port, "mission_control",
                                                 logs / "mission-inline-retry.log", proxy.url, retry_attempts=3)
                confirmed = expect(post(str(uuid.uuid4())), 201)
                check(proxy.received_result.is_set() and confirmed["status"] == "RESOURCES_RESERVED"
                      and reservation_for(confirmed["preparationAttemptId"])
                      == confirmed["reservationResult"]["reservationId"]
                      and stock() == 50 and mission_count() == 6,
                      "Inline retry did not recover the committed reservation")
                stop_service(mission_process)
                mission_process = None
            print("PASS: slow response after commit recovered by bounded inline retry")

            mission_process = start_service(java, mission_jar, mission_port, db_port, "mission_control",
                                             logs / "mission-burst.log", logistics_url, recovery_enabled=True)

            def create_under_load(index):
                began = time.monotonic()
                response = post(str(uuid.uuid4()), 1, f"Burst survey {index}")
                elapsed = (time.monotonic() - began) * 1000
                check(response[0] in (201, 202), f"Unexpected burst response {response[0]}")
                return response[2]["missionId"], elapsed

            with concurrent.futures.ThreadPoolExecutor(max_workers=12) as executor:
                burst = list(executor.map(create_under_load, range(12)))
            for mission_id, _ in burst:
                check(wait_for_terminal(mission_id)["status"] == "RESOURCES_RESERVED",
                      "Burst mission did not recover")

            check(stock() == 38 and mission_count() == 18, "Burst changed inventory incorrectly")
            durations = sorted(elapsed for _, elapsed in burst)
            p95 = durations[(95 * len(durations) + 99) // 100 - 1]
            active_calls = []
            for line in (logs / "mission-burst.log").read_text(encoding="utf-8").splitlines():
                try:
                    record = json.loads(line)
                except json.JSONDecodeError:
                    continue
                if "activeCalls" in record:
                    active_calls.append(int(record["activeCalls"]))
            check(active_calls and max(active_calls) <= 8, "Configured call limit was exceeded")
            print(f"PASS: burst; p95 POST={p95:.0f} ms, observed maximum active calls={max(active_calls)}")
            print("All M1 and M2 cross-process checks passed.")
```

For the two existing recovery scenario success messages, use `PASS: stopped Logistics, bounded failure, automatic worker recovery` and `PASS: reply lost after commit, pending lookup, Mission Control restart and automatic recovery`. These scenarios now use GET polling to await the worker instead of sending a new POST.

The service launcher defaults to a single inline HTTP attempt and disables the background worker for the early M1 contract cases. These are isolated test settings. The stopped-Logistics scenario and the restarted Mission Control scenario explicitly enable automatic recovery. The lost-response proxy forwards a real reservation, obtains its committed reply, then delays that reply beyond the read timeout. The first test uses one inline attempt to create a pending state deliberately. The later inline-retry test allows three attempts to verify that the same delayed response can be recovered synchronously.

Build and run the cross-process check from the repository root. Docker must be running. Use Java 25 to launch the application JARs.

```powershell
.\services\mission-control\gradlew.bat -p services\mission-control bootJar
.\services\logistics\gradlew.bat -p services\logistics bootJar
python tests/mvp/verify_workflow.py
```

If the default Java executable is an earlier JDK, pass the path to the Java 25 executable with `--java`. This is the same isolated test harness as in M1. Its temporary database and application processes are removed when the test finishes.

### 5.8 Observe, measure, and complete M2

For manual inspection, restart Mission Control against the existing development database so Flyway applies V2. Keep any existing missions. Start Logistics and Mission Control using [section 4.4](#44-run-both-services). Flyway updates the schema in place.

Use Swagger at <http://localhost:8081/swagger-ui.html>. Create a new mission with a fresh idempotency key and stop Logistics while intentionally creating another mission. A pending response contains a `Location` header and a mission ID. Restart Logistics within the automatic recovery budget and look up that same mission with GET, without repeating the POST. The worker should advance the saved attempt to a known terminal outcome.

To inspect the recovery schedule, run these read-only queries in IntelliJ or Supabase Studio.

```sql
select m.mission_id, m.idempotency_key, a.preparation_attempt_id,
       a.status, a.failed_rounds, a.next_retry_at, a.last_failure,
       a.lease_token, a.lease_until
from mission_control.missions m
join mission_control.preparation_attempts a on a.mission_id = m.mission_id
order by a.next_retry_at nulls last;

select status, count(*)
from mission_control.preparation_attempts
group by status;

select count(*) as paused_pending_attempts
from mission_control.preparation_attempts
where status in ('PENDING', 'PENDING_RECONCILIATION')
  and next_retry_at is null;
```

When a row is paused, inspect `last_failure` and the correlated service logs. After correcting the underlying problem, repeat the original POST with its original idempotency key and payload. The same attempt identity is required.

The updated cross-process script runs a burst of 12 distinct mission requests, observes the final state of every mission, and reports p95 POST latency and the observed maximum of the outbound concurrency samples. The configured permit limit is eight per Mission Control process. A burst can return pending responses, which should subsequently converge through the worker. Compare the output before and after tuning `max-concurrent-calls`. The duration is specific to your development machine, and the sampled maximum can be lower than the configured capacity if calls finish quickly.

| Observation | Questions to answer |
| --- | --- |
| Retry events | Did the client preserve the attempt ID and wait between transient failures? |
| Circuit transitions | Did repeated failures open the circuit? Did healthy probes close it? |
| `activeCalls` and p95 POST time | Did the bulkhead limit remote work? How did the burst affect caller latency? |
| `failed_rounds` and `next_retry_at` | Is the backlog observable? Does it decrease as Logistics recovers? |
| Lease token and expiry | Can another worker safely resume a row when its original owner disappears? |
| Mission and attempt IDs in both services' JSON logs | Can you correlate the whole preparation round across services? |
| Final reservation and available balance | Did every intended operation have at most one reservation effect? |

**Acceptance criteria:**

- Both service builds and all M1 and M2 JUnit tests pass independently.
- All existing M1 contract, validation, replay, and concurrency cases pass.
- Each inline retry uses the original preparation attempt ID and unchanged payload. The retry count and delays are bounded.
- Confirmed business rejection, malformed replies, and permanent HTTP conflicts have the documented distinct behavior.
- Repeated transient or slow calls open the circuit, denied calls defer work, and healthy half-open probes can restore availability.
- Concurrent callers and workers can share one database safely. Expired claims are reclaimable, and stale tokens cannot overwrite a newer claim or terminal result.
- Due attempts recover automatically, including an intent committed before its first HTTP request, a stopped Logistics service, and a response lost after Logistics commits.
- Restarting Mission Control preserves the mission, lease metadata, and original reservation identity. Recovery converges to one committed reservation effect.
- A paused unknown outcome remains queryable and manually recoverable. Automatic retry budgets and minimum delays are respected.
- The burst test respects the outbound permit limit and verifies inventory after all pending work finishes.
- The database connection pool and database transaction timeouts are configured, and the HTTP wait is outside local database transactions.
- The test databases and test processes are disposable, and manual development data is preserved.

Verify all these cases before proceeding to Weather Simulator at M3. The next service introduces a read-only dependency, allowing us to compare its failure handling with the state-changing fuel reservation.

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
