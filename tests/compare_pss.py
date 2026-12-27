"""Report a paired sample. Noise in emulator PSS makes a hard threshold misleading."""
import re
import sys
from pathlib import Path


def sample(path):
    line = next(line for line in Path(path).read_text().splitlines() if "ram=PASS " in line)
    return {key: int(value) for key, value in re.findall(r"(\w+)=(\d+)", line)}


base, current = map(sample, sys.argv[1:])
if base["tiles"] != current["tiles"]:
    raise ValueError("Different dock sizes")
print("### Android 14 · PSS (KiB)")
print("| Сценарий | 2.5.2 | Текущая сборка | Разница | Изменение |")
print("| --- | ---: | ---: | ---: | ---: |")
for key, label in [("frontKiB", "Домашний экран"), ("bg13KiB", "Фон, 13 с"), ("bg52KiB", "Фон, 52 с")]:
    old, new = base[key], current[key]
    delta = new - old
    percent = f"{delta / old:+.1%}" if old else "—"
    print(f"| {label} | {old} | {new} | {delta:+d} | {percent} |")
print("\nОдин замер на эмуляторе. Отрицательная разница означает снижение PSS. Порог не задан.")
