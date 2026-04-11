#!/bin/bash
# init.sh — Scaffold Android Room DB kit
set -e
echo "Scaffolding android-room-db..."
mkdir -p app/src/main/java/com/oakstack/roomdb/database/entities
mkdir -p app/src/main/java/com/oakstack/roomdb/database/dao
mkdir -p app/src/main/java/com/oakstack/roomdb/database/converters
mkdir -p app/src/main/java/com/oakstack/roomdb/database/migrations
mkdir -p app/src/main/java/com/oakstack/roomdb/repository
mkdir -p app/src/test/java/com/oakstack/roomdb

cat > settings.gradle.kts << 'EOF'
rootProject.name = "android-room-db"
include(":app")
EOF

cat > .gitignore << 'EOF'
.gradle/
build/
local.properties
*.iml
.idea/
*.apk
.env
EOF

echo "✅ android-room-db scaffold complete!"
