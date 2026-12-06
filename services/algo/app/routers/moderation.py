from fastapi import APIRouter, HTTPException

from app.models.moderation import ModerationRequest, ModerationResponse
from app.services.ai_moderation import (
    AiModerationService,
    ModerationReviewRequired,
    ModerationUnavailable,
)

router = APIRouter()
service = AiModerationService()


@router.post("/api/moderation/check", response_model=ModerationResponse)
def check_content(request: ModerationRequest) -> ModerationResponse:
    try:
        return service.check(request.text)
    except ModerationReviewRequired:
        raise HTTPException(status_code=422, detail={"code": "AI_REVIEW_REQUIRED"}) from None
    except ModerationUnavailable as error:
        raise HTTPException(
            status_code=503, detail={"code": error.code}
        ) from None
