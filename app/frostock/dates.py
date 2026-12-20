"""Datumsrechnung für die Haltbarkeit: Monate addieren, ohne über das Monatsende hinauszugehen."""

import calendar
import datetime as dt


def add_months(day: dt.date, months: int) -> dt.date:
    month_index = day.month - 1 + months
    year = day.year + month_index // 12
    month = month_index % 12 + 1
    last_day = calendar.monthrange(year, month)[1]
    return dt.date(year, month, min(day.day, last_day))


def default_best_before(frozen_on: dt.date) -> dt.date:
    return add_months(frozen_on, 6)
