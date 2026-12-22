"""Eingaben der API. JSON nutzt camelCase, im Code snake_case. Unbekannte Felder werden abgelehnt."""

from __future__ import annotations

import datetime as dt
from typing import Annotated, Literal

from pydantic import AfterValidator, BaseModel, ConfigDict, Field, StringConstraints
from pydantic.alias_generators import to_camel

Name40 = Annotated[str, StringConstraints(strip_whitespace=True, min_length=1, max_length=40)]
Name80 = Annotated[str, StringConstraints(strip_whitespace=True, min_length=1, max_length=80)]
Color = Annotated[str, StringConstraints(pattern=r"^#[0-9A-Fa-f]{6}$")]
Code6 = Annotated[str, StringConstraints(pattern=r"^[0-9]{6}$")]
Version = Annotated[int, Field(ge=1, le=2**31 - 1)]
SortOrder = Annotated[int, Field(ge=-1_000_000, le=1_000_000)]
Id = Annotated[str, StringConstraints(max_length=64)]


def _plausible_year(value: dt.date) -> dt.date:
    if not 1900 <= value.year <= 2999:
        raise ValueError("Jahr außerhalb von 1900 bis 2999")
    return value


Day = Annotated[dt.date, AfterValidator(_plausible_year)]


class Base(BaseModel):
    model_config = ConfigDict(alias_generator=to_camel, populate_by_name=True, extra="forbid")


# Gefrierschränke, Fächer
class FreezerIn(Base):
    name: Name40
    sort_order: SortOrder = 0


class FreezerPatch(Base):
    version: Version
    name: Name40 | None = None
    sort_order: SortOrder | None = None


class CompartmentIn(Base):
    freezer_id: Id
    number: int = Field(ge=1, le=999)
    label: str | None = Field(default=None, max_length=40)


class CompartmentPatch(Base):
    version: Version
    number: int | None = Field(default=None, ge=1, le=999)
    label: str | None = Field(default=None, max_length=40)


# Kategorien
class CategoryIn(Base):
    name: Name40
    color: Color
    parent_id: Id | None = None
    sort_order: SortOrder = 0


class CategoryPatch(Base):
    version: Version
    name: Name40 | None = None
    color: Color | None = None
    parent_id: Id | None = None
    sort_order: SortOrder | None = None


# Artikel
class ArticleIn(Base):
    name: Name80
    packs: int = Field(default=1, ge=0, le=9999)
    grams: int | None = Field(default=None, ge=0, le=100000)
    portions: int | None = Field(default=None, ge=0, le=9999)
    frozen_on: Day
    best_before: Day | None = None
    note: str | None = Field(default=None, max_length=500)
    compartment_id: Id
    category_ids: list[Id] = Field(default_factory=list, max_length=200)


class ArticlePatch(Base):
    version: Version
    name: Name80 | None = None
    packs: int | None = Field(default=None, ge=0, le=9999)
    grams: int | None = Field(default=None, ge=0, le=100000)
    portions: int | None = Field(default=None, ge=0, le=9999)
    frozen_on: Day | None = None
    best_before: Day | None = None
    note: str | None = Field(default=None, max_length=500)
    category_ids: list[Id] | None = Field(default=None, max_length=200)


class AdjustIn(Base):
    version: Version
    field: Literal["packs", "grams", "portions"]
    delta: int = Field(ge=-9999, le=9999)
    add_to_shopping: bool = False


class MoveIn(Base):
    version: Version
    compartment_id: Id


# Einkauf, Einstellungen, Geräte
class ShoppingIn(Base):
    name: Name80
    note: str | None = Field(default=None, max_length=200)


class ShoppingPatch(Base):
    version: Version
    name: Name80 | None = None
    note: str | None = Field(default=None, max_length=200)
    done: bool | None = None


class SettingsPatch(Base):
    soon_days: int | None = Field(default=None, ge=1, le=365)


class PairIn(Base):
    code: Code6
    name: Name40


class VersionOnly(Base):
    version: Version


# ---------- Importdatei ----------
# Angenommen wird alles, was der Export erzeugt. Abgeleitete Felder (status, color, …) werden ignoriert. IDs müssen
# keine UUID sein (z. B. in einer selbst erstellten Importdatei), aber aus unkritischen Zeichen bestehen.

ImportId = Annotated[str, StringConstraints(pattern=r"^[A-Za-z0-9_-]{1,64}$")]
Timestamp = Annotated[str, StringConstraints(max_length=40,
                                             pattern=r"^\d{4}-\d{2}-\d{2}T[0-9:.]+(Z|[+-]\d{2}:\d{2})$")]
Amount = Annotated[int, Field(ge=0, le=1_000_000)]


class ImportBase(BaseModel):
    model_config = ConfigDict(alias_generator=to_camel, populate_by_name=True, extra="ignore")


class ImportRecord(ImportBase):
    id: ImportId
    version: Version = 1
    updated_at: Timestamp | None = None


class ImportFreezer(ImportRecord):
    name: Name40
    sort_order: int = Field(default=0, ge=-2**53, le=2**53)


class ImportCompartment(ImportRecord):
    freezer_id: ImportId
    number: int = Field(ge=1, le=999)
    label: str | None = Field(default=None, max_length=40)


class ImportCategory(ImportRecord):
    name: Name40
    color: Color
    parent_id: ImportId | None = None
    sort_order: int = Field(default=0, ge=-2**53, le=2**53)


class ImportArticle(ImportRecord):
    name: Name80
    packs: Amount
    grams: Amount | None = None
    portions: Amount | None = None
    frozen_on: dt.date
    best_before: dt.date
    note: str | None = Field(default=None, max_length=500)
    compartment_id: ImportId
    category_ids: list[ImportId] = Field(default_factory=list)


class ImportShopping(ImportRecord):
    name: Name80
    note: str | None = Field(default=None, max_length=200)
    done: bool = False


class ImportMovement(ImportBase):
    id: ImportId
    article_id: ImportId | None = None
    article_name: Name80
    kind: Literal["create", "adjust", "move", "delete"]
    field: Literal["packs", "grams", "portions"] | None = None
    delta: int | None = Field(default=None, ge=-1_000_000, le=1_000_000)
    from_compartment_id: ImportId | None = None
    to_compartment_id: ImportId | None = None
    device: str | None = Field(default=None, max_length=40)
    at: Timestamp


class ImportSettings(ImportBase):
    soon_days: int | None = Field(default=None, ge=1, le=365)


class ImportFile(ImportBase):
    settings: ImportSettings = Field(default_factory=ImportSettings)
    freezers: list[ImportFreezer] = Field(default_factory=list)
    compartments: list[ImportCompartment] = Field(default_factory=list)
    categories: list[ImportCategory] = Field(default_factory=list)
    articles: list[ImportArticle] = Field(default_factory=list)
    shopping_items: list[ImportShopping] = Field(default_factory=list)
    movements: list[ImportMovement] = Field(default_factory=list)
