"""HTTP-Schnittstelle: Routen, Fehlerformat, Ereignisstrom und Auslieferung der Weboberfläche."""

from __future__ import annotations

import asyncio
import json
import logging
import mimetypes
import sqlite3
from contextlib import asynccontextmanager
from pathlib import Path
from typing import Annotated, Any

from fastapi import APIRouter, Body, Depends, FastAPI, Query, Request
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse, StreamingResponse
from fastapi.staticfiles import StaticFiles
from starlette.concurrency import run_in_threadpool

from . import __version__, auth, config, service
from .db import Database
from .errors import ApiError
from .middleware import BodyLimit, SecurityHeaders
from .schemas import (
    AdjustIn, ArticleIn, ArticlePatch, CategoryIn, CategoryPatch, CompartmentIn, CompartmentPatch, FreezerIn,
    FreezerPatch, MoveIn, PairIn, SettingsPatch, ShoppingIn, ShoppingPatch,
)

log = logging.getLogger("frostock")
mimetypes.add_type("application/manifest+json", ".webmanifest")

api = APIRouter(prefix="/api/v1")


def _changes(body: Any, exclude: set[str] = frozenset(), not_null: set[str] = frozenset()) -> dict:
    """Nur die Felder, die der Client wirklich gesendet hat. null ist nur bei erlaubten Feldern gültig."""
    data = body.model_dump(exclude_unset=True, exclude={"version", *exclude})
    for key in not_null:
        if key in data and data[key] is None:
            raise ApiError(422, "validation_error", "Dieses Feld darf nicht leer sein.", fields=[key])
    return data


def get_db(request: Request) -> Database:
    return request.app.state.db


def get_device(request: Request, db: Database = Depends(get_db)) -> dict:
    device = auth.authenticate(db, auth.bearer_token(request.headers.get("authorization")))
    auth.touch_device(db, device)
    return device


VersionQuery = Annotated[int, Query(ge=1, le=2**31 - 1)]


# ---------- Gesundheit und Kopplung ----------

@api.get("/health")
def health() -> dict:
    return {"status": "ok", "version": __version__}


@api.post("/devices/codes")
def new_code(db: Database = Depends(get_db), _: dict = Depends(get_device)) -> dict:
    return auth.create_pairing_code(db)


@api.post("/devices/pair", status_code=201)
def pair(body: PairIn, db: Database = Depends(get_db)) -> dict:
    return auth.pair_device(db, body.code, body.name)


@api.get("/devices")
def devices(db: Database = Depends(get_db), _: dict = Depends(get_device)) -> list[dict]:
    return auth.list_devices(db)


@api.delete("/devices/{device_id}", status_code=204)
def revoke(device_id: str, db: Database = Depends(get_db), device: dict = Depends(get_device)) -> None:
    """„me“ steht für das anfragende Gerät, das seine eigene ID nicht kennen muss."""
    auth.revoke_device(db, device["id"] if device_id == "me" else device_id)


# ---------- Gefrierschränke und Fächer ----------

@api.get("/freezers")
def list_freezers(db: Database = Depends(get_db), _: dict = Depends(get_device)) -> list[dict]:
    return service.list_freezers(db)


@api.post("/freezers", status_code=201)
def create_freezer(body: FreezerIn, db: Database = Depends(get_db), _: dict = Depends(get_device)) -> dict:
    return service.create_freezer(db, body.model_dump())


@api.patch("/freezers/{freezer_id}")
def patch_freezer(freezer_id: str, body: FreezerPatch, db: Database = Depends(get_db),
                  _: dict = Depends(get_device)) -> dict:
    return service.update_freezer(db, freezer_id, body.version, _changes(body, not_null={"name", "sort_order"}))


@api.delete("/freezers/{freezer_id}", status_code=204)
def remove_freezer(freezer_id: str, version: VersionQuery, db: Database = Depends(get_db),
                   _: dict = Depends(get_device)) -> None:
    service.delete_freezer(db, freezer_id, version)


@api.get("/compartments")
def list_compartments(freezer_id: str | None = Query(None, alias="freezerId"), db: Database = Depends(get_db),
                      _: dict = Depends(get_device)) -> list[dict]:
    return service.list_compartments(db, freezer_id)


@api.post("/compartments", status_code=201)
def create_compartment(body: CompartmentIn, db: Database = Depends(get_db), _: dict = Depends(get_device)) -> dict:
    return service.create_compartment(db, body.model_dump())


@api.patch("/compartments/{comp_id}")
def patch_compartment(comp_id: str, body: CompartmentPatch, db: Database = Depends(get_db),
                      _: dict = Depends(get_device)) -> dict:
    return service.update_compartment(db, comp_id, body.version, _changes(body, not_null={"number"}))


@api.delete("/compartments/{comp_id}", status_code=204)
def remove_compartment(comp_id: str, version: VersionQuery, db: Database = Depends(get_db),
                       _: dict = Depends(get_device)) -> None:
    service.delete_compartment(db, comp_id, version)


# ---------- Kategorien ----------

@api.get("/categories")
def list_categories(db: Database = Depends(get_db), _: dict = Depends(get_device)) -> list[dict]:
    return service.list_categories(db)


@api.post("/categories", status_code=201)
def create_category(body: CategoryIn, db: Database = Depends(get_db), _: dict = Depends(get_device)) -> dict:
    return service.create_category(db, body.model_dump())


@api.patch("/categories/{cat_id}")
def patch_category(cat_id: str, body: CategoryPatch, db: Database = Depends(get_db),
                   _: dict = Depends(get_device)) -> dict:
    return service.update_category(db, cat_id, body.version,
                                   _changes(body, not_null={"name", "color", "sort_order"}))


@api.delete("/categories/{cat_id}", status_code=204)
def remove_category(cat_id: str, version: VersionQuery, db: Database = Depends(get_db),
                    _: dict = Depends(get_device)) -> None:
    service.delete_category(db, cat_id, version)


# ---------- Artikel ----------

@api.get("/articles")
def list_articles(
    q: str | None = None,
    freezer_id: str | None = Query(None, alias="freezerId"),
    compartment_id: str | None = Query(None, alias="compartmentId"),
    category_id: list[str] | None = Query(None, alias="categoryId"),
    status: list[str] | None = Query(None),
    sort: str = "bestBefore",
    db: Database = Depends(get_db),
    _: dict = Depends(get_device),
) -> list[dict]:
    return service.list_articles(db, q=q, freezer_id=freezer_id, compartment_id=compartment_id,
                                 category_ids=category_id, statuses=status, sort=sort)


@api.get("/articles/{article_id}")
def get_article(article_id: str, db: Database = Depends(get_db), _: dict = Depends(get_device)) -> dict:
    return service.get_article(db, article_id)


@api.post("/articles", status_code=201)
def create_article(body: ArticleIn, db: Database = Depends(get_db), device: dict = Depends(get_device)) -> dict:
    return service.create_article(db, body.model_dump(), device["name"])


@api.patch("/articles/{article_id}")
def patch_article(article_id: str, body: ArticlePatch, db: Database = Depends(get_db),
                  device: dict = Depends(get_device)) -> dict:
    return service.update_article(db, article_id, body.version,
                                  _changes(body, not_null={"name", "packs", "frozen_on", "best_before"}),
                                  device["name"])


@api.delete("/articles/{article_id}", status_code=204)
def remove_article(article_id: str, version: VersionQuery, db: Database = Depends(get_db),
                   device: dict = Depends(get_device)) -> None:
    service.delete_article(db, article_id, version, device["name"])


@api.post("/articles/{article_id}/adjust")
def adjust(article_id: str, body: AdjustIn, db: Database = Depends(get_db), device: dict = Depends(get_device)) -> dict:
    return service.adjust_article(db, article_id, body.model_dump(), device["name"])


@api.post("/articles/{article_id}/move")
def move(article_id: str, body: MoveIn, db: Database = Depends(get_db), device: dict = Depends(get_device)) -> dict:
    return service.move_article(db, article_id, body.model_dump(), device["name"])


@api.get("/movements")
def movements(article_id: str | None = Query(None, alias="articleId"), limit: int = Query(50, ge=1, le=500),
              db: Database = Depends(get_db), _: dict = Depends(get_device)) -> list[dict]:
    return service.list_movements(db, article_id, limit)


# ---------- Einkauf und Einstellungen ----------

@api.get("/shopping")
def list_shopping(db: Database = Depends(get_db), _: dict = Depends(get_device)) -> list[dict]:
    return service.list_shopping(db)


@api.post("/shopping", status_code=201)
def create_shopping(body: ShoppingIn, db: Database = Depends(get_db), _: dict = Depends(get_device)) -> dict:
    return service.create_shopping(db, body.model_dump())


@api.patch("/shopping/{item_id}")
def patch_shopping(item_id: str, body: ShoppingPatch, db: Database = Depends(get_db),
                   _: dict = Depends(get_device)) -> dict:
    return service.update_shopping(db, item_id, body.version, _changes(body, not_null={"name", "done"}))


@api.delete("/shopping/{item_id}", status_code=204)
def remove_shopping(item_id: str, version: VersionQuery, db: Database = Depends(get_db),
                    _: dict = Depends(get_device)) -> None:
    service.delete_shopping(db, item_id, version)


@api.get("/settings")
def get_settings(db: Database = Depends(get_db), _: dict = Depends(get_device)) -> dict:
    return service.get_settings(db)


@api.patch("/settings")
def patch_settings(body: SettingsPatch, db: Database = Depends(get_db), _: dict = Depends(get_device)) -> dict:
    return service.update_settings(db, body.soon_days)


# ---------- Sync, Ereignisse, Export und Import ----------

@api.get("/sync")
def sync(since: int = Query(0, ge=0, le=2**63 - 1), db: Database = Depends(get_db), _: dict = Depends(get_device)) -> dict:
    return service.sync_since(db, since)


@api.get("/events")
async def events(request: Request, db: Database = Depends(get_db),
                 device: dict = Depends(get_device)) -> StreamingResponse:
    async def stream():
        last = None
        ticks = 0
        while not await request.is_disconnected():
            # Ein inzwischen abgemeldetes Gerät bekommt keine weiteren Ereignisse
            if not await run_in_threadpool(auth.is_active, db, device["id"]):
                return
            seq = await run_in_threadpool(db.current_seq)
            if seq != last:
                last = seq
                yield f"event: changed\ndata: {json.dumps({'cursor': seq})}\n\n"
            ticks += 1
            if ticks % 25 == 0:
                yield ": ping\n\n"
            await asyncio.sleep(1)

    return StreamingResponse(stream(), media_type="text/event-stream",
                             headers={"Cache-Control": "no-cache", "X-Accel-Buffering": "no"})


@api.get("/export")
def export(db: Database = Depends(get_db), _: dict = Depends(get_device)) -> JSONResponse:
    return JSONResponse(service.export_all(db), headers={"Content-Disposition": 'attachment; filename="frostock-export.json"'})


@api.post("/import")
def import_data(data: dict = Body(...), db: Database = Depends(get_db), _: dict = Depends(get_device)) -> dict:
    confirm = data.pop("confirm", None)
    service.import_all(db, data, confirm)
    return {"status": "ok"}


# ---------- Anwendung ----------

class _RevalidatedFiles(StaticFiles):
    """Oberfläche immer beim Server nachfragen (ETag), damit nach einem Update keine alte Version aus dem Browser kommt."""

    async def get_response(self, path, scope):
        response = await super().get_response(path, scope)
        response.headers["Cache-Control"] = "no-cache"
        return response


def create_app(data_dir: Path | None = None, web_dir: Path | None = None) -> FastAPI:
    db = Database((data_dir or config.DATA_DIR) / "frostock.db")

    @asynccontextmanager
    async def lifespan(app: FastAPI):
        with db.read() as conn:
            paired = auth.has_devices(conn)
        if not paired:
            code = auth.create_pairing_code(db)
            log.warning("Kein Gerät gekoppelt. Kopplungscode: %s (gültig bis %s)", code["code"], code["expiresAt"])
        yield

    app = FastAPI(title="Frostock", version=__version__, lifespan=lifespan,
                  docs_url=None, redoc_url=None, openapi_url=None)
    app.state.db = db

    @app.exception_handler(ApiError)
    async def api_error(_: Request, exc: ApiError) -> JSONResponse:
        return JSONResponse({"error": exc.code, "message": exc.message, **exc.extra}, status_code=exc.status)

    @app.exception_handler(RequestValidationError)
    async def validation_error(_: Request, exc: RequestValidationError) -> JSONResponse:
        fields = sorted({".".join(str(p) for p in err["loc"][1:]) for err in exc.errors() if len(err["loc"]) > 1})
        return JSONResponse({"error": "validation_error", "message": "Eingabe ungültig.", "fields": fields},
                            status_code=422)

    @app.exception_handler(sqlite3.IntegrityError)
    async def integrity_error(_: Request, exc: sqlite3.IntegrityError) -> JSONResponse:
        log.warning("Eingabe passt nicht zur Datenbank: %s", exc)
        return JSONResponse({"error": "validation_error", "message": "Eingabe passt nicht zur Datenbank."},
                            status_code=422)

    app.include_router(api)
    app.add_middleware(BodyLimit, db=db)
    app.add_middleware(SecurityHeaders)

    web = web_dir or config.WEB_DIR
    if web.is_dir():
        app.mount("/", _RevalidatedFiles(directory=web, html=True), name="web")
    return app


app = create_app()
