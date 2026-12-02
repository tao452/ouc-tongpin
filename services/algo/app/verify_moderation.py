"""One-shot deployment check; uses one synthetic text and never prints a key."""

import json
from urllib.parse import urlsplit

from app.routers.moderation import service
from app.services.ai_moderation import (
    AiModerationService,
    ModerationReviewRequired,
    ModerationUnavailable,
)


def main() -> int:
    if not isinstance(service, AiModerationService):
        print(json.dumps({"status": "FAIL", "reason": "NOT_AI_ENGINE"}))
        return 1
    # Configuration is checked before reporting any provider metadata.
    if not service.configured():
        print(json.dumps({"engine": "ai", "status": "FAIL", "reason": "AI_NOT_CONFIGURED"}))
        return 1
    report = {"engine": "ai", "provider": urlsplit(service.base_url).hostname,
              "model": service.model, "status": "FAIL"}
    try:
        result = service.check("今天下午找同学一起去图书馆自习")
        if result.passed:
            report["status"] = "PASS"
        else:
            report["reason"] = "SYNTHETIC_TEXT_BLOCKED"
    except ModerationReviewRequired:
        report["reason"] = "AI_REVIEW_REQUIRED"
    except ModerationUnavailable as error:
        report["reason"] = error.code
    print(json.dumps(report, ensure_ascii=False))
    return 0 if report["status"] == "PASS" else 1


if __name__ == "__main__":
    raise SystemExit(main())
