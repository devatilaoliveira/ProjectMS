# Flyway and database migrations

## Start with a missing table

Imagine Logistics runs on your laptop because you created an inventory table by hand in Studio. A teammate clones the repository and starts the same code. Their database has the `logistics` schema, but their first inventory query fails because the table only exists on your laptop.

A **database migration** is a versioned change to a database. In ProjectMS, a migration is usually a SQL file committed to Git. **Flyway** finds those files, runs the pending versions in order, and records the result in `flyway_schema_history`. Your teammate can now reproduce the table by running the same migration. [Flyway versioned migrations](https://documentation.red-gate.com/fd/versioned-migrations-273973333.html)

## Follow a migration through ProjectMS

| Step | What happens |
| --- | --- |
| Supabase creates the service schemas | The shared migration in `supabase/migrations/` creates the `logistics` and `mission_control` schemas in the local PostgreSQL database. |
| Logistics starts | Spring Boot runs Flyway. Flyway reads Logistics' migrations from `src/main/resources/db/migration/` and applies them to `logistics`. Mission Control follows the same process for `mission_control`. |
| You load sample fuel | After Flyway creates `logistics.inventory_items`, the local seed script inserts the sample fuel. A migration sets up the table. The seed gives you data to try the workflow. |

Both services can have a `V1` because each service has its own migration history table. If you already see `flyway_schema_history` in Studio, that tells you Flyway initialized its history table. Check its rows to see which migrations actually ran. [ProjectMS database setup](../implementation-step-by-step.md#41-create-the-mvp-schemas) · [Spring Boot database initialization](https://docs.spring.io/spring-boot/how-to/data-initialization.html#howto.data-initialization.migration-tool.flyway) · [Flyway schema history](https://documentation.red-gate.com/flyway/flyway-concepts/migrations/flyway-schema-history-table)

## Three situations you’ll encounter

### A teammate starts with a fresh database

Suppose Logistics has the following migration. This is a small example for the lesson. The ProjectMS implementation plan calls for a `V1` that also creates the reservation tables. [Logistics implementation plan](../implementation-step-by-step.md#42-implement-logistics-first)

**Example migration `V1__create_inventory_items.sql`**

```sql
create table logistics.inventory_items (
    sku text primary key,
    available_quantity integer not null check (available_quantity >= 0)
);
```

`V1` is the version, `__` separates it from the description, and `.sql` identifies the script. On the first successful startup, Flyway runs `V1` and records it. On the next startup, Flyway sees that `V1` already ran and skips it. An already-applied migration can contain a plain `CREATE TABLE` because Flyway tracks whether it needs to run. [Flyway versioned migrations](https://documentation.red-gate.com/fd/versioned-migrations-273973333.html)

### You need a new column after `V1` is shared

The team wants an optional inventory description. If you change `V1` after your teammate applied it, their database still has the old table. Flyway validation detects that the file’s **checksum**, a value calculated from the script, differs from the one in their history table. Keep the original `V1` and add a new file for the change. [Flyway schema history and validation](https://documentation.red-gate.com/flyway/flyway-concepts/migrations/flyway-schema-history-table)

**Example migration `V2__add_inventory_description.sql`**

```sql
alter table logistics.inventory_items add column description text;
```

A fresh database runs `V1` and then `V2`. Your teammate’s database already has `V1`, so it runs only `V2`. Both reach the same table structure through their own history.

### A migration fails halfway through

Imagine a later migration adds a column and then tries to fill it using a misspelled table name. For ordinary PostgreSQL statements running in a transaction, Flyway stops and PostgreSQL rolls back the changes from that migration. Earlier successful migrations stay applied. Read the error, check the database state, and fix and retry a migration that has never been applied successfully in a shared environment. For a change that has already shipped, keep the applied script and use a later migration to correct it. Statements that run outside a transaction can require cleanup before a retry. [Flyway migration transaction handling](https://documentation.red-gate.com/fd/schema-model-273973399.html)

## Interview questions and sample answers

Flyway is used in enterprise database deployments, so these questions focus on how teams ship schema changes. [Redgate Flyway enterprise case studies](https://www.red-gate.com/products/flyway/case-studies/)

**Why use Flyway if you can run SQL in Studio?** Flyway gives the team reviewed SQL in Git, an order in which to apply it, and a record of what ran in each database. A teammate can reproduce the same schema from the repository.

**What is in `flyway_schema_history`?** It records migration versions, checksums, and outcomes. Flyway uses it to find pending migrations and detect changed scripts during validation.

**How do you fix a checksum mismatch?** First find out why the file differs from the applied version. If someone edited a shared migration, restore the original script from version control and put the intended change into the next version.

**How would you test a new migration?** Apply the full history to a clean database. Then apply the new migration to a database at the previous version with representative rows. Check both the resulting structure and the existing data.

**How would you rename a column while old and new application versions are running?** Add the new column while keeping the old one. Copy the existing data and deploy compatible code in stages. Remove the old column in a later migration once every running version has stopped using it.
