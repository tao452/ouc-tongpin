"""Generate disposable local-CI secrets. Never overwrite an existing developer .env."""
import secrets
from pathlib import Path

values = {
    "MYSQL_ROOT_PASSWORD": secrets.token_hex(24),
    "MYSQL_DATABASE": "ouc_tongpin",
    "MYSQL_USER": "tongpin",
    "MYSQL_PASSWORD": secrets.token_hex(24),
    "MYSQL_PORT": "3307",
    "REDIS_PASSWORD": secrets.token_hex(24),
    "ANON_ID_SECRET": secrets.token_hex(32),
    "JWT_SECRET": secrets.token_hex(32),
    "WX_MOCK_ENABLED": "true",
    "QA_SYNTHETIC_ENV": "companion-ci",
    "ADMIN_USER_IDS": "900000001",
    "WEB_PORT": "8080",
    # Disposable transport fixture inside the algo container, never a real provider key.
    "MODERATION_AI_BASE_URL": "http://127.0.0.1:18081",
    "MODERATION_AI_API_KEY": secrets.token_hex(32),
    "MODERATION_AI_MODEL": "ci-contract-fixture",
}
with Path(".env").open("x", encoding="utf-8") as output:
    output.write("\n".join(f"{key}={value}" for key, value in values.items()) + "\n")
print("Generated disposable .env (values omitted)")
