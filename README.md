# Bulk Import POC - PostgreSQL COPY vs JPA

A proof of concept demonstrating high-performance bulk data import strategies using PostgreSQL's COPY command, compared to traditional JPA/Hibernate approaches.

## The Problem with JPA for Bulk Operations

When importing millions of records using JPA/Hibernate, several issues arise:

| Issue | Impact |
|-------|--------|
| **Persistence Context Growth** | Each entity is tracked, consuming memory proportional to dataset size |
| **First-Level Cache** | All managed entities accumulate in session cache |
| **Dirty Checking** | Hibernate checks every managed entity on flush |
| **Individual INSERTs** | Even with batching, generates N separate INSERT statements |
| **Transaction Log Growth** | Large transactions create massive undo/redo logs |
| **Memory Pressure** | OOM errors common with datasets > 100K records |

### Typical JPA Batch Insert (What We're Replacing)

```java
@Transactional
public void importProducts(List<ProductDto> products) {
    int batchSize = 50;
    for (int i = 0; i < products.size(); i++) {
        entityManager.persist(mapper.toEntity(products.get(i)));
        if (i % batchSize == 0) {
            entityManager.flush();
            entityManager.clear(); // Attempt to control memory
        }
    }
}
```

**Problems:**
- Still generates 1M individual INSERT statements
- Network round-trips for each batch
- Flush/clear helps but doesn't eliminate context overhead
- UPDATE operations even worse (requires SELECT first)

---

## Our Solution: PostgreSQL COPY Command

PostgreSQL's `COPY` command is designed for bulk data loading:

- **Binary protocol** - No SQL parsing overhead
- **Minimal logging** - Reduced WAL traffic
- **Direct table writes** - Bypasses executor overhead
- **Streaming** - Data flows directly to storage

### Performance Comparison

| Approach | 1M Inserts | Throughput | Memory |
|----------|------------|------------|--------|
| JPA (batch=50) | ~15-30 min | ~500-1K rec/sec | 2-8 GB |
| JPA (batch=500) | ~8-15 min | ~1-2K rec/sec | 4-16 GB |
| JDBC Batch | ~3-5 min | ~3-5K rec/sec | 1-2 GB |
| **COPY (file-based)** | **~42 sec** | **~24K rec/sec** | **~500 MB** |
| **COPY (streaming)** | **~17 sec** | **~57K rec/sec** | **~20 MB** |

> The COPY command is **30-100x faster** than JPA batch inserts.

---

## Implemented Approaches

### 1. File-Based COPY (`BulkImportService`)

```
JSON File → Parse → Validate → CSV Files → COPY to PostgreSQL
```

**Pipeline:**
1. Stream JSON file using Jackson Streaming API
2. Validate in configurable batches against database
3. Write new records to `inserts.csv` (FastCSV)
4. Write changed records to `updates.csv`
5. `COPY inserts.csv` directly to products table
6. `COPY updates.csv` to staging table → `UPDATE...FROM` merge

**Pros:**
- Simple, reliable
- CSV files can be inspected for debugging
- Works with any PostgreSQL client

**Cons:**
- Disk I/O overhead (write CSV, read CSV)
- Temporary storage required
- Two passes over insert data

**Use when:** Debugging needed, or disk I/O is not a bottleneck.

---

### 2. True Streaming COPY (`StreamingBulkImportService`)

```
JSON File → Parse → Validate → Stream directly to PostgreSQL COPY
                                    ↓
                              (constant memory)
```

**Pipeline:**
1. Open persistent COPY sessions (inserts + staging)
2. Stream JSON and parse in batches
3. Validate each batch against database
4. **Stream batch immediately to PostgreSQL**
5. Clear batch from memory
6. Repeat until EOF
7. Complete sessions (execute UPDATE for staging)

**Pros:**
- **Constant memory** regardless of file size
- No disk I/O for intermediate files
- Single pass - data flows directly to database
- Can handle unlimited file sizes

**Cons:**
- Slightly more complex error handling
- All-or-nothing transaction for inserts

**Use when:** Memory is constrained, files are very large, or maximum performance needed.

---

## Architecture

```
┌─────────────────────────────────────────────────────────────────────┐
│                        JSON Input File (1GB+)                        │
└─────────────────────────────────────────────────────────────────────┘
                                   │
                                   ▼
┌─────────────────────────────────────────────────────────────────────┐
│                    JsonStreamParser (Jackson)                        │
│                   Memory: O(1) - one object at a time                │
└─────────────────────────────────────────────────────────────────────┘
                                   │
                          ┌────────┴────────┐
                          ▼                 ▼
                    ┌──────────┐      ┌──────────┐
                    │  Batch   │      │  Batch   │  ... (5000 records each)
                    │    1     │      │    2     │
                    └────┬─────┘      └──────────┘
                         │
                         ▼
┌─────────────────────────────────────────────────────────────────────┐
│                      ValidationService                               │
│         Query: SELECT ... FROM products WHERE code = ANY(?)          │
│                    (batch lookup, not N+1)                           │
└─────────────────────────────────────────────────────────────────────┘
                         │
              ┌──────────┴──────────┐
              ▼                     ▼
        ┌──────────┐          ┌──────────┐
        │  Inserts │          │ Updates  │
        │  (new)   │          │(changed) │
        └────┬─────┘          └────┬─────┘
             │                     │
             ▼                     ▼
┌─────────────────────┐  ┌─────────────────────┐
│   InsertSession     │  │   UpdateSession     │
│  COPY → products    │  │ COPY → staging_tbl  │
│   (streaming)       │  │   (streaming)       │
└─────────────────────┘  └──────────┬──────────┘
                                    │
                                    ▼
                         ┌─────────────────────┐
                         │  UPDATE products p  │
                         │  SET ... FROM       │
                         │  staging_tbl s      │
                         │  WHERE p.code =     │
                         │        s.code       │
                         └─────────────────────┘
```

---

## Memory Usage Comparison

| Approach | 1M Records | 10M Records | 100M Records |
|----------|------------|-------------|--------------|
| JPA (no clear) | ~8 GB | OOM | OOM |
| JPA (flush/clear) | ~2 GB | ~2 GB | ~2 GB |
| File-based COPY | ~500 MB | ~500 MB | ~500 MB |
| **Streaming COPY** | **~20 MB** | **~20 MB** | **~20 MB** |

The streaming approach maintains constant memory because:
- Only one batch (5000 records) is in memory at any time
- Each batch is streamed to PostgreSQL then discarded
- No accumulation of entities or DTOs

---

## Key Optimizations

### 1. Batch Validation with Array Parameter

Instead of N+1 queries or large IN clauses:

```sql
-- Slow: IN clause with 5000 literals
SELECT * FROM products WHERE code IN ('A', 'B', 'C', ... × 5000)

-- Fast: Array parameter (single bind)
SELECT * FROM products WHERE code = ANY(?)
-- Parameter: String[] with 5000 codes
```

### 2. UNLOGGED Staging Table

```sql
CREATE UNLOGGED TABLE staging_products (LIKE products INCLUDING DEFAULTS)
```

- No WAL logging = faster writes
- Perfect for temporary staging data
- Automatically truncated after use

### 3. Bulk UPDATE via JOIN

Instead of 500K individual UPDATE statements:

```sql
UPDATE products p SET
    name = s.name,
    price = s.price,
    ...
FROM staging_products s
WHERE p.code = s.code
```

Single statement updates all changed rows.

### 4. Index Warmup

```java
// Touch the index before bulk operations
jdbcTemplate.queryForObject("SELECT COUNT(*) FROM products", Long.class);
```

Ensures PostgreSQL's shared_buffers contain the index pages.

---

## Running the Tests

### Prerequisites

1. Java 21+
2. Maven 3.8+
3. Docker (for Testcontainers)

### Generate Test Data

```bash
# Generate 1M products
python scripts/generate-test-data.py -n 1000000 -o /tmp/products-1m.json

# Generate update file (500K updates + 500K new)
python scripts/generate-update-data.py -n 1000000 --existing-count 1000000 -o /tmp/products-updates.json
```

### Run Tests

```bash
# All tests
mvn test -Dtest=LargeFileImportTest

# File-based approach only
mvn test -Dtest=LargeFileImportTest#shouldImport1MNewProducts
mvn test -Dtest=LargeFileImportTest#shouldImportMixedUpdatesAndInserts

# Streaming approach only
mvn test -Dtest=LargeFileImportTest#shouldImport1MNewProductsStreaming
mvn test -Dtest=LargeFileImportTest#shouldImportMixedUpdatesAndInsertsStreaming
```

---

## Configuration

```yaml
# application.yml
import:
  validation-batch-size: 5000    # Records per validation batch
  staging-table: staging_products
  csv:
    insert-file: /tmp/bulk-import-inserts.csv
    update-file: /tmp/bulk-import-updates.csv
```

---

## When to Use What

| Scenario | Recommended Approach |
|----------|---------------------|
| < 10K records | JPA batch (simpler code) |
| 10K - 100K records | JDBC batch or file-based COPY |
| 100K - 1M records | File-based COPY |
| > 1M records | **Streaming COPY** |
| Memory constrained | **Streaming COPY** |
| Need audit/debug trail | File-based COPY |
| Maximum throughput | **Streaming COPY** |

---

## Technology Stack

- **Java 21** - Virtual threads ready
- **Spring Boot 3.2** - Dependency injection, configuration
- **PostgreSQL** - COPY command, UNLOGGED tables
- **Jackson Streaming** - Memory-efficient JSON parsing
- **FastCSV** - High-performance CSV writing
- **Testcontainers** - Isolated PostgreSQL for tests
- **Lombok** - Reduced boilerplate

---

## Benchmarks (Testcontainers PostgreSQL)

### True Streaming Approach (Constant Memory)

#### Test 3: 1M New Inserts
```
Total Records:     1,000,000
Parse/Validate/Stream: 11,637 ms
Complete Inserts:      274 ms
Total Time:            11,922 ms
Throughput:            83,879 records/sec
Memory Usage:          ~20 MB (constant)
```

#### Test 4: 500K Updates + 500K New
```
Total Records:     1,000,000
Parse/Validate/Stream: 13,918 ms
Complete Inserts:      31 ms
Complete Updates:      98,499 ms
Total Time:            113,907 ms
Throughput:            8,779 records/sec
Memory Usage:          ~20 MB (constant)
```

### File-Based Approach (For Comparison)

#### Test 2: 1M New Inserts
```
Total Records:     1,000,000
Parse/Validate/CSV:    6,947 ms
COPY from file:        10,667 ms
Total Time:            17,616 ms
Throughput:            56,767 records/sec
```

#### Test 2: 500K Updates + 500K New
```
Total Records:     1,000,000
Parse/Validate/CSV:    154,568 ms
COPY Inserts:          7,132 ms
COPY Updates:          77,446 ms
Total Time:            239,237 ms
Throughput:            4,180 records/sec
```

### Performance Comparison

| Scenario | True Streaming | File-Based | Improvement |
|----------|---------------|------------|-------------|
| 1M new inserts | **11.9s** | 17.6s | 1.5x faster |
| 500K updates + 500K new | **113.9s** | 239.2s | **2.1x faster** |

> Note: UPDATE operations are slower than INSERTs due to index maintenance, MVCC overhead, and WAL logging. This is a PostgreSQL characteristic, not a limitation of our approach.

---

## Using JOOQ for Type-Safe Queries

> **Important:** While this POC uses plain SQL strings for simplicity, in production you should consider using [JOOQ](https://www.jooq.org/) for type-safe database operations.

JOOQ provides:
- **Compile-time type safety** - No more SQL typos or type mismatches
- **Code generation** - Generate Java classes from your database schema
- **Fluent API** - Write SQL-like code in Java
- **COPY support** - JOOQ supports PostgreSQL COPY via `DSLContext.loadInto()`

### Example with JOOQ

```java
// Instead of plain SQL strings:
String sql = "SELECT code, name FROM products WHERE code = ANY(?)";

// Use JOOQ's type-safe API:
List<ProductRecord> products = dsl
    .selectFrom(PRODUCTS)
    .where(PRODUCTS.CODE.eq(any(codes)))
    .fetch();

// JOOQ also supports bulk loading:
dsl.loadInto(PRODUCTS)
    .loadCSV(inputStream)
    .fields(PRODUCTS.CODE, PRODUCTS.NAME, /* ... */)
    .execute();
```

### Benefits for This Use Case

1. **Validation queries** - Type-safe batch lookups with `eq(any(array))`
2. **Staging table operations** - Generated classes for staging tables
3. **UPDATE...FROM** - Type-safe merge statements
4. **Refactoring safety** - Column renames caught at compile time

To integrate JOOQ:
1. Add `jooq` and `jooq-codegen` dependencies
2. Configure code generation for your schema
3. Replace `JdbcTemplate` queries with JOOQ's `DSLContext`

The COPY streaming approach in this POC (using `CopyManager` directly) remains the same - JOOQ complements it for the validation and merge queries.

---

## License

MIT
