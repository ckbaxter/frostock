"""Eingaben der API. JSON nutzt camelCase, im Code snake_case. Unbekannte Felder werden abgelehnt."""

from __future__ import annotations

import datetime as dt
from typing import Annotated, Literal

from pydantic import BaseModel, ConfigDict, Field, StringConstraints
from pydantic.alias_generators import to_camel

Name40 = Annotated[str, StringConstraints(strip_whitespace=True, min_length=1, max_length=40)]
Name80 = Annotated[str, StringConstraints(strip_whitespace=True, min_length=1, max_length=80)]
Color = Annotated[str, StringConstraints(pattern=r"^#[0-9A-Fa-f]{6}$")]
Code6 = Annotated[str, StringConstraints(pattern=r"^[0-9]{6}$")]


class Base(BaseModel):
    model_config = ConfigDict(alias_generator=to_camel, populate_by_name=True, extra="forbid")


# Gefrierschränke, Fächer
class FreezerIn(Base):
    name: Name40
    sort_order: int = 0


class FreezerPatch(Base):
    version: int
    name: Name40 | None = None
    sort_order: int | None = None


class CompartmentIn(Base):
    freezer_id: str
    number: int = Field(ge=1, le=999)
    label: str | None = Field(default=None, max_length=40)


class CompartmentPatch(Base):
    version: int
    number: int | None = Field(default=None, ge=1, le=999)
    label: str | None = Field(default=None, max_length=40)


# Kategorien
class CategoryIn(Base):
    name: Name40
    color: Color
    parent_id: str | None = None
    sort_order: int = 0


class CategoryPatch(Base):
    version: int
    name: Name40 | None = None
    color: Color | None = None
    parent_id: str | None = None
    sort_order: int | None = None


# Artikel
class ArticleIn(Base):
    name: Name80
    packs: int = Field(default=1, ge=0, le=9999)
    grams: int | None = Field(default=None, ge=0, le=100000)
    portions: int | None = Field(default=None, ge=0, le=9999)
    frozen_on: dt.date
    best_before: dt.date | None = None
    note: str | None = Field(default=None, max_length=500)
    compartment_id: str
    category_ids: list[str] = Field(default_factory=list)


class ArticlePatch(Base):
    version: int
    name: Name80 | None = None
    packs: int | None = Field(default=None, ge=0, le=9999)
    grams: int | None = Field(default=None, ge=0, le=100000)
    portions: int | None = Field(default=None, ge=0, le=9999)
    frozen_on: dt.date | None = None
    best_before: dt.date | None = None
    note: str | None = Field(default=None, max_length=500)
    category_ids: list[str] | None = None


class AdjustIn(Base):
    version: int
    field: Literal["packs", "grams", "portions"]
    delta: int = Field(ge=-9999, le=9999)
    add_to_shopping: bool = False


class MoveIn(Base):
    version: int
    compartment_id: str


# Einkauf, Einstellungen, Geräte
class ShoppingIn(Base):
    name: Name80
    note: str | None = Field(default=None, max_length=200)


class ShoppingPatch(Base):
    version: int
    name: Name80 | None = None
    note: str | None = Field(default=None, max_length=200)
    done: bool | None = None


class SettingsPatch(Base):
    soon_days: int | None = Field(default=None, ge=1, le=365)


class PairIn(Base):
    code: Code6
    name: Name40


class VersionOnly(Base):
    version: int
