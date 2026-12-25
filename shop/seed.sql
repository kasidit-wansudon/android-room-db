-- The database a new installation of the sample starts with. It has version 1 on purpose, so every first
-- start runs all migrations. The tables are those of catalogue/schemas/.../1.json.
--
--   rm -f shop/src/main/assets/seed.db && sqlite3 shop/src/main/assets/seed.db < shop/seed.sql

PRAGMA user_version = 1;
CREATE TABLE products (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, sku TEXT NOT NULL, name TEXT NOT NULL, description TEXT, price REAL NOT NULL, stock INTEGER NOT NULL DEFAULT 0, category_id INTEGER, created_at INTEGER NOT NULL);
CREATE UNIQUE INDEX index_products_sku ON products (sku);
CREATE TABLE categories (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, name TEXT NOT NULL, icon TEXT);
CREATE UNIQUE INDEX index_categories_name ON categories (name);
CREATE TABLE tags (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, name TEXT NOT NULL);
CREATE UNIQUE INDEX index_tags_name ON tags (name);
CREATE TABLE product_tags (product_id INTEGER NOT NULL, tag_id INTEGER NOT NULL, PRIMARY KEY(product_id, tag_id));

INSERT INTO categories VALUES (1, 'Coffee', NULL), (2, 'Tea', NULL), (3, 'Equipment', NULL);
INSERT INTO tags VALUES (1, 'whole bean'), (2, 'thai'), (3, 'gift'), (4, 'iced');
INSERT INTO products VALUES
  (1, 'CF-101', 'กาแฟคั่วเข้ม ดอยช้าง 250 g', 'Dark roast from Chiang Rai, chocolate and nuts', 285.0, 14, 1, 1767200400000),
  (2, 'CF-102', 'กาแฟคั่วกลาง แม่จันใต้ 250 g', 'Medium roast, washed, orange and honey', 320.0, 0, 1, 1767200400000),
  (3, 'CF-201', 'Drip bag, box of 10', 'กาแฟดริปซอง พกพาสะดวก', 219.5, 42, 1, 1767200400000),
  (4, 'TE-101', 'ชาเขียวมัทฉะ 100 g', 'Matcha for lattes', 390.0, 6, 2, 1767200400000),
  (5, 'TE-102', 'ชาไทย 400 g', 'Thai tea mix for the classic iced tea with milk', 85.25, 33, 2, 1767200400000),
  (6, 'EQ-301', 'Paper filters 02, 100 pieces', 'กระดาษกรองทรงกรวย', 129.99, 0, 3, 1767200400000),
  (7, 'EQ-302', 'Hand grinder', 'Steel burrs, 25 g', 1890.0, 3, 3, 1767200400000);
INSERT INTO product_tags VALUES (1, 1), (1, 2), (2, 1), (2, 2), (3, 3), (4, 3), (5, 2), (5, 4), (7, 3);
