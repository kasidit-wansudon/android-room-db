# android-room-db

Comprehensive Android Room database toolkit with complex relations, full-text search (FTS5), automatic migrations, and clean repository pattern.

## Features
- Room database with @Entity, @Dao, @Database
- One-to-many, many-to-many relations
- Full-text search with FTS5
- Automatic and manual migrations
- Database Inspector integration
- Pre-populated database support
- Backup and restore
- TypeConverters for complex types

## Tech Stack
- Kotlin 1.9+
- Android API 26+
- Room 2.6
- Coroutines + Flow
- Hilt (DI)

## Database Schema

```sql
-- Products
CREATE TABLE products (
  id          INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
  sku         TEXT NOT NULL UNIQUE,
  name        TEXT NOT NULL,
  description TEXT,
  price       REAL NOT NULL,
  stock       INTEGER NOT NULL DEFAULT 0,
  category_id INTEGER,
  created_at  INTEGER NOT NULL
);

-- Categories
CREATE TABLE categories (
  id   INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
  name TEXT NOT NULL UNIQUE,
  icon TEXT
);

-- FTS virtual table
CREATE VIRTUAL TABLE products_fts USING fts5(
  name, description,
  content=products, content_rowid=id
);

-- Tags (many-to-many)
CREATE TABLE tags (
  id   INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
  name TEXT NOT NULL UNIQUE
);

CREATE TABLE product_tags (
  product_id INTEGER NOT NULL,
  tag_id     INTEGER NOT NULL,
  PRIMARY KEY (product_id, tag_id)
);
```

## API Reference

| Method | Endpoint | Description |
|--------|----------|-------------|
| GET  | /api/v1/products | List/search products |
| POST | /api/v1/products | Create product |
| GET  | /api/v1/products/:id | Get product detail |
| PUT  | /api/v1/products/:id | Update product |
| DELETE | /api/v1/products/:id | Delete product |

## Quick Start
```bash
./init.sh
# Open in Android Studio
```
