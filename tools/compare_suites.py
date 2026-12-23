#!/usr/bin/env python3
"""
Compares the two integration-testing orders on the SAME 19 seeded defects.
Reads docs/logs/defect-matrix.json (top-down, S1-S4) and docs/logs/defect-matrix-bottomup.json (bottom-up, B1-B4)
that tools/defect_matrix.py writes, prints a Markdown report and saves it to docs/comparison.md.
"""
import json
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
td = {d["id"]: d for d in json.loads((ROOT / "docs/logs/defect-matrix.json").read_text(encoding="utf-8"))["defects"]}
bu = {d["id"]: d for d in json.loads((ROOT / "docs/logs/defect-matrix-bottomup.json").read_text(encoding="utf-8"))["defects"]}


def index(stage):
    return int(stage[1]) if stage else None


ids = sorted(td)
rows, td_idx, bu_idx = [], {}, {}
for i in ids:
    t, b = td[i], bu[i]
    td_idx[i], bu_idx[i] = index(t["first_detected"]), index(b["first_detected"])
    rows.append(f'| {i} | {t["layer"]} | {t["title"]} | {t["first_detected"] or "не найден"} | {b["first_detected"] or "не найден"} |')

n = len(ids)
lines = ["# Сравнение: «сверху вниз» и «снизу вверх» на одних и тех же 19 дефектах", "",
         "| ID | Слой | Дефект | Сверху вниз: впервые | Снизу вверх: впервые |", "|---|---|---|---|---|"] + rows

lines += ["", "## Накопительная доля найденных дефектов по номеру этапа", "",
          "| Этап по порядку | Сверху вниз (S) | Снизу вверх (B) |", "|---|---|---|"]
for k in range(1, 5):
    a = sum(1 for i in ids if td_idx[i] and td_idx[i] <= k)
    b = sum(1 for i in ids if bu_idx[i] and bu_idx[i] <= k)
    lines.append(f"| {k}-й | {a} из {n} ({round(100 * a / n)} %) | {b} из {n} ({round(100 * b / n)} %) |")

both = [i for i in ids if td_idx[i] and bu_idx[i]]
earlier_td = [i for i in both if td_idx[i] < bu_idx[i]]
earlier_bu = [i for i in both if bu_idx[i] < td_idx[i]]
same = [i for i in both if td_idx[i] == bu_idx[i]]
mean_td = sum(td_idx[i] for i in both) / len(both)
mean_bu = sum(bu_idx[i] for i in both) / len(both)
only_bu = [i for i in ids if not td_idx[i] and bu_idx[i]]
only_td = [i for i in ids if td_idx[i] and not bu_idx[i]]

lines += ["", "## Итоги", "",
          f"- Найдено: сверху вниз {sum(1 for i in ids if td_idx[i])} из {n}, снизу вверх {sum(1 for i in ids if bu_idx[i])} из {n}.",
          f"- Среди {len(both)} дефектов, найденных обоими порядками, средний номер этапа первого обнаружения: "
          f"сверху вниз {mean_td:.2f}, снизу вверх {mean_bu:.2f}.",
          f"- Раньше сверху вниз: {len(earlier_td)} ({', '.join(earlier_td)}); раньше снизу вверх: {len(earlier_bu)} ({', '.join(earlier_bu)}); "
          f"на том же по номеру этапе: {len(same)} ({', '.join(same)}).",
          f"- Найдено только снизу вверх: {', '.join(only_bu) or 'нет'}; только сверху вниз: {', '.join(only_td) or 'нет'}."]

by_layer = {}
for i in ids:
    by_layer.setdefault(td[i]["layer"], []).append(i)
lines += ["", "## По слоям: номер этапа первого обнаружения (среднее)", "", "| Слой | Дефектов | Сверху вниз | Снизу вверх |", "|---|---|---|---|"]
for layer, group in by_layer.items():
    t = [td_idx[i] for i in group if td_idx[i]]
    b = [bu_idx[i] for i in group if bu_idx[i]]
    lines.append(f"| {layer} | {len(group)} | {sum(t) / len(t):.1f} (найдено {len(t)}) | {sum(b) / len(b):.1f} (найдено {len(b)}) |")

text = "\n".join(lines) + "\n"
(ROOT / "docs" / "comparison.md").write_text(text, encoding="utf-8")
print(text)
