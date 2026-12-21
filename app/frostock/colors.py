"""Textfarbe auf einer Kategoriefarbe: Der Server wählt Weiß oder Schwarz nach WCAG-Kontrast.

Graue Töne (kaum Farbanteil) bis mittlerer Helligkeit bekommen immer Weiß, auch wenn Schwarz rechnerisch
knapp mehr Kontrast hätte. Kräftige mittlere Farben (z. B. das Grün von „Gemüse“) bekommen ebenfalls Weiß,
sobald Weiß mindestens 4:1 Kontrast hat. Das gilt für Clients und Server gleich.
"""

GRAU_MAX_FARBABSTAND = 32
GRAU_MAX_HELLIGKEIT = 0.35
WEISS_MIN_KONTRAST = 4.0


def _channel(value: int) -> float:
    c = value / 255
    return c / 12.92 if c <= 0.03928 else ((c + 0.055) / 1.055) ** 2.4


def luminance(hex_color: str) -> float:
    h = hex_color.lstrip("#")
    r, g, b = (int(h[i:i + 2], 16) for i in (0, 2, 4))
    return 0.2126 * _channel(r) + 0.7152 * _channel(g) + 0.0722 * _channel(b)


def _is_grey(hex_color: str) -> bool:
    h = hex_color.lstrip("#")
    channels = [int(h[i:i + 2], 16) for i in (0, 2, 4)]
    return max(channels) - min(channels) <= GRAU_MAX_FARBABSTAND


def text_color_for(background: str) -> str:
    lum = luminance(background)
    if _is_grey(background) and lum <= GRAU_MAX_HELLIGKEIT:
        return "#FFFFFF"
    contrast_white = 1.05 / (lum + 0.05)
    if contrast_white >= WEISS_MIN_KONTRAST:
        return "#FFFFFF"
    contrast_black = (lum + 0.05) / 0.05
    return "#FFFFFF" if contrast_white >= contrast_black else "#000000"
