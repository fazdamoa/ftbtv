from fastapi import APIRouter

# /v1/items/{id}/sources, /v1/requests and /v1/jobs live in app/playback/routes.py and call
# app.acquisition.service. Nothing to route here.
router = APIRouter()
