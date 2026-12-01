from fastapi import APIRouter, HTTPException

from app.models.moderation import ModerationRequest, ModerationResponse
from app.services.ai_moderation import AiModerationService, ModerationUnavailable

router = APIRouter()
service = AiModerationService()


@router.post("/api/moderation/check", response_model=ModerationResponse)
def check_content(request: ModerationRequest) -> ModerationResponse:
    try:
        return service.check(request.text)
    except ModerationUnavailable:
        raise HTTPException(
            status_code=503, detail="AI content check unavailable; retry later"
        ) from None
