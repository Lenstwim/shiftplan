"""Читает файл .Shifter (это обычная SQLite-база) и считает часы по дням.
Запуск: python shifter_parser.py Calendar.Shifter  ->  hours.json
"""
import html, json, re, sqlite3, sys
from datetime import date


def span(start, end):
    """Минуты между "HH:MM" и "HH:MM" (ночная смена переходит через полночь)."""
    if not start or not end:
        return 0
    to_min = lambda s: int(s[:2]) * 60 + int(s[3:5])
    return (to_min(end) - to_min(start)) % 1440


def shift_minutes(s):
    if s["calcularTiempoTurnoManual"]:
        v = str(s["tiempoTurno"] or "")  # бывает текст "ЧЧ:ММ"
        if ":" in v:
            h, m = v.split(":")
            return int(h) * 60 + int(m)
        return int(v or 0)
    total = span(s["horaInicio1"], s["horaFinal1"])
    if s["turnoPartido"]:
        total += span(s["horaInicio2"], s["horaFinal2"])
    return max(total - (s["tiempoDescanso"] or 0), 0)


def parse(path):
    db = sqlite3.connect(path)
    db.row_factory = sqlite3.Row
    shifts = {r["_id"]: r for r in db.execute("SELECT * FROM tablaTurnos")}
    result = []
    for d in db.execute("SELECT * FROM dias WHERE fecha > 10000000 ORDER BY fecha"):
        total = 0
        for n in (1, 2):
            shift = shifts.get(d[f"turno{n}"])
            if shift:
                total += shift_minutes(shift)
            total += (d[f"horasExtraT{n}"] or 0) - (d[f"salidaAnticipadaT{n}"] or 0)
        if total or d["notas"]:
            y, rest = divmod(d["fecha"], 10000)
            m, day = divmod(rest, 100)
            result.append({
                "date": date(y, m + 1, day).isoformat(),  # месяц хранится с 0
                "hours": round(total / 60, 2),
                "note": html.unescape(re.sub("<[^>]+>", "", d["notas"] or "")).strip(),
            })
    db.close()
    return result


if __name__ == "__main__":
    data = parse(sys.argv[1])
    with open("hours.json", "w", encoding="utf-8") as f:
        json.dump(data, f, ensure_ascii=False, indent=2)
    print(f"Дней: {len(data)} -> hours.json")
