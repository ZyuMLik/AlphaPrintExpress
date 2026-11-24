# Профессор Шакти — особые факты v1.0 (15)

**Статус: draft, содержательная кандидатная подборка. Не подключено к APE, MySQL и production.**

## Что внутри

- `shakti-special-facts.seed.json`: 15 необычных фактов, **по 3 на каждую из 5 категорий**.
- `validate_shakti_special.py`: offline-проверка JSON, идентификаторов, обязательных полей, длины, равномерности и синтаксиса URL (не HTTP-доступности).
- `special-rotation-contract.md`: проект правил ротации и отображения.

У каждого особого факта есть собственный ID `SHK-SP-001`–`SHK-SP-015`, самостоятельный текст, авторский юмористический комментарий кошки Шакти, URL первоисточника и дата подготовительной проверки. Реплики Шакти — **художественные**, не научные утверждения.

## Подготовка в Linux VM

Из корня `~/Projects/AlphaPrintExpress`:

```bash
python3 docs/content/candidates/v1.3/ape_shakti_facts/special-v1.0/validate_shakti_special.py \
  --file docs/content/candidates/v1.3/ape_shakti_facts/special-v1.0/shakti-special-facts.seed.json \
  --ordinary docs/content/candidates/v1.3/ape_shakti_facts/shakti-facts.seed.json
```

**Контент**: источники были подобраны и сопоставлены с текстами по официальным публикациям ESA, NASA, NOAA, Smithsonian, Duke, MIT/CSIRO, ECB, DENSO WAVE, USGS и Computer History Museum на 2026-11-23. Полный автоматический HTTP-прогон всех 15 URL и редакционная вычитка специалистом перед релизом ещё не выполнены. Обычные 160 фактов также остаются в статусе draft.

## Принцип сборки

- Не включать особые факты в `shakti-facts.seed.json` на 160 фактов.
- Не изменять ID и порядок обычных 160 фактов.
- Не включать данные автоматически в `static` или БД.
- Рекомендуется сохранять сначала локальным коммитом после проверки; push и deploy — только по отдельному решению.
