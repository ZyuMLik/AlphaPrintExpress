# Научная библиотека профессора Шакти — v1.2 (120 фактов)

Статус: **draft** — редакционная коллекция, не часть работающего приложения.

- Включает все 80 фактов из v1.1 **без изменений содержимого и ID**.
- Добавляет 40 новых фактов: SHK-083…SHK-122, по 8 в каждую категорию.
- Полный файл: `shakti-facts.seed.json` (формат первой редакции).
- Только дополнения: `shakti-facts.additions.json` — для сравнения.
- У каждого нового факта есть ссылка на исходную страницу музея, NASA, NOAA, HP, Fedrigoni и т. д.
- Проверены JSON-структура, длины, количество, уникальность ID, сохранность первых 80 записей.
- **Не проводилась автоматическая проверка HTTP-доступности каждого URL**. Редакционная и научная вычитка всех 120 фактов остаётся задачей до релиза.

## Установка на Linux VM

Не перезаписывайте основной черновик `docs/content/ape_shakti_facts/`.

```bash
cd ~/Projects/AlphaPrintExpress || exit 1
mkdir -p docs/content/candidates/v1.2
unzip -n /media/sf_VM-Exchange/WorkingGPT/APE.it/APE-Shakti-Facts-Seed-v1.2-120.zip -d docs/content/candidates/v1.2/
python3 -m json.tool docs/content/candidates/v1.2/ape_shakti_facts/shakti-facts.seed.json >/dev/null && echo 'JSON: PASS'
```

### Проверка существующих 80

```bash
python3 - <<'PY2'
import json
from pathlib import Path
a=json.loads(Path('docs/content/candidates/v1.1/ape_shakti_facts/shakti-facts.seed.json').read_text())
b=json.loads(Path('docs/content/candidates/v1.2/ape_shakti_facts/shakti-facts.seed.json').read_text())
print('FIRST 80: ', 'IDENTICAL' if b['facts'][:80] == a['facts'] else 'DIFFERENT')
print('TOTAL: ', len(b['facts']))
PY2
```

**Никакого автоматического подключения к APE / БД / VPS / новогодней теме.**
