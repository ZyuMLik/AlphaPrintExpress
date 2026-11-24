# Профессор Шакти 2.0. Редакторские изменения Release Candidate

23 ноября 2026 · этап 1.4

Подготовлены [обычная](ordinary.rc.json) и [особая](special.rc.json) коллекции со статусом `draft`. Внесены правки по всем 65 замечаниям категории B из [научного аудита](../SCIENTIFIC-AUDIT-v1.3.md). У SHK-SP-003 отдельно изменена только реплика, чтобы шутка про голограмму не звучала как описание способа печати. Тексты, источники, категории, ID и даты проверки всех 110 фактов исходной категории A сохранены.

## Итог после редакции

| Категория | A | B | C | Всего |
| --- | ---: | ---: | ---: | ---: |
| Полиграфия | 35 | 0 | 0 | 35 |
| Мир животных | 35 | 0 | 0 | 35 |
| Космос | 35 | 0 | 0 | 35 |
| Наука и природа | 35 | 0 | 0 | 35 |
| История изобретений | 35 | 0 | 0 | 35 |
| **Всего** | 175 | 0 | 0 | 175 |
| В том числе особые | 15 | 0 | 0 | 15 |

A означает, что исправленный тезис поддерживают изученные материалы, а основные источники пригодны для этой редакции. Для первоначальной группы A сохраняется оценка научного аудита. B означает, что отредактированный тезис подкреплён, но прямой доступ к полной карточке или документу нужно проверить перед утверждением. C означал бы открытый вопрос о достоверности основного тезиса. Статусы относятся к редакторской оценке, статус JSON остаётся `draft`.

## Изменённые записи

В первой ссылке каждой строки указан `source_url` из RC. Дополнительные ссылки показывают, какой материал подтверждает отдельную часть тезиса. Дата `reviewed_on` для 65 заново проверенных фактов приведена к дате этой проверки.

| ID | Класс в RC | Что исправлено и почему | Источники |
| --- | :---: | --- | --- |
| SHK-001 | A | Уточнён принцип мокрого офсета, выставочная ссылка заменена техническим руководством EPA. | [nepis.epa.gov](https://nepis.epa.gov/Exe/ZyPURL.cgi?Dockey=P1009O71.TXT) |
| SHK-002 | A | Сохранён точный текст, недоступная в аудите ссылка заменена описанием переноса через обрезиненный цилиндр. | [nepis.epa.gov](https://nepis.epa.gov/Exe/ZyPURL.cgi?Dockey=P1009O71.TXT) |
| SHK-003 | A | Описаны отдельные формы и приводка для конкретного процесса. Подтверждение дополнено технической схемой EPA. | [helpx.adobe.com](https://helpx.adobe.com/indesign/desktop/print/ink-and-color-management/process-colors-cmyk-overview.html), [Техническое руководство EPA](https://nepis.epa.gov/Exe/ZyPURL.cgi?Dockey=P1009O71.TXT), [Adobe о приводочных метках](https://helpx.adobe.com/illustrator/desktop/save-and-export/export-files-to-different-formats/add-printers-marks-and-bleeds.html) |
| SHK-004 | A | Мгновенная обработка ограничена описанным классом оборудования. | [mimaki.com](https://mimaki.com/news/product/entry-88955.html) |
| SHK-007 | A | Оставлена подтверждённая Epson последовательность. Настройка зеркалирования зависит от рабочего процесса и в выбранном руководстве не указана. | [epson.com](https://epson.com/dtg-dtf-printers-for-makers) |
| SHK-008 | A | Описан процесс с порошком без вывода о всех технологиях переноса. | [epson.com](https://epson.com/dtg-dtf-printers-for-makers) |
| SHK-044 | A | Общий принцип отделён от примера офорта и от фактов о ротационной глубокой печати. | [www.metmuseum.org](https://www.metmuseum.org/perspectives/materials-and-techniques-printmaking-etching) |
| SHK-047 | A | Уточнено, что рисунок предшествует обработке формы. Добавлена профильная карточка The Met. | [www.metmuseum.org](https://www.metmuseum.org/perspectives/materials-and-techniques-printmaking-lithograph) |
| SHK-048 | A | Факт сосредоточен на раздельных цветовых секциях. О ячейках рассказывает SHK-049. | [www.epa.gov](https://www.epa.gov/sites/default/files/2020-11/documents/c4s09-2.pdf) |
| SHK-049 | A | Добавлена роль размера ячейки. Механизм относится к ротогравюре. | [www.epa.gov](https://www.epa.gov/sites/default/files/2020-11/documents/c4s09-2.pdf) |
| SHK-123 | A | Убрана оценка числа оттенков без заданного цветового охвата. | [helpx.adobe.com](https://helpx.adobe.com/indesign/desktop/print/ink-and-color-management/process-colors-cmyk-overview.html) |
| SHK-124 | A | Различены два способа растрирования. Добавлен глоссарий Fedrigoni. | [specialpapers.fedrigoni.com](https://specialpapers.fedrigoni.com/nam/glossary/) |
| SHK-SP-001 | A | Названа конкретная банкнота из руководства ЕЦБ. Убрано сравнение микротекста с линией. | [www.ecb.europa.eu](https://www.ecb.europa.eu/euro/pdf/material/192528_ECB_CASHIER_DEP_EN_Specimen.pdf) |
| SHK-SP-003 | A | Не оставлять читателю впечатление, что голографические символы нанесены обычным рисунком. Изменена только реплика. | [www.ecb.europa.eu](https://www.ecb.europa.eu/press/pr/date/2019/html/ecb.pr190528~b1158f43b6.en.html) |
| SHK-014 | A | PDF NOAA заменён карточкой Florida Museum о морском коньке с хватательным хвостом. | [www.floridamuseum.ufl.edu](https://www.floridamuseum.ufl.edu/discover-fish/species-profiles/lined-seahorse/) |
| SHK-015 | A | Назван изученный вид. Университетская карточка подтверждает маскировку и открывание банок в опытах. | [caseagrant.ucsd.edu](https://caseagrant.ucsd.edu/seafood-profiles/giant-pacific-octopus) |
| SHK-042 | A | Повторное чтение Cornell подтвердило обе функции, включая увлажнение. Сохранён смысл, уточнены поверхность и характер защиты. | [www.vet.cornell.edu](https://www.vet.cornell.edu/departments-centers-and-institutes/cornell-feline-health-center/health-information/feline-health-topics/feline-vision-problems-host-possible-causes) |
| SHK-061 | A | Сохранено различие активного полёта и планирования. Выбрана страница NPS. | [www.nps.gov](https://www.nps.gov/subjects/bats/how-bats-fly.htm) |
| SHK-062 | A | Недоступная при аудите ссылка заменена материалом NPS об эхолокации и поиске насекомых. | [www.nps.gov](https://www.nps.gov/subjects/bats/echolocation.htm) |
| SHK-064 | A | Добавлено ограничение по видам. Механизм подтверждает объяснение Florida Museum. | [www.floridamuseum.ufl.edu](https://www.floridamuseum.ufl.edu/exhibits/blog/butterfly-moment-how-do-they-taste/) |
| SHK-066 | A | Числа раскрывают диапазон оценки для одного экземпляра, указанный в отчёте COSEWIC. | [www.canada.ca](https://www.canada.ca/en/environment-climate-change/services/species-risk-public-registry/cosewic-assessments-status-reports/greenland-shark-2025.html) |
| SHK-096 | A | Конкретизировано строение и убран повтор про нервную систему из SHK-095. | [ocean.si.edu](https://ocean.si.edu/ocean-life/invertebrates/jellyfish-and-comb-jellies) |
| SHK-131 | A | Уточнены видовая группа и параметры танца. Добавлено руководство NC State. | [content.ces.ncsu.edu](https://content.ces.ncsu.edu/honey-bee-dance-language) |
| SHK-135 | A | Однополушарный сон описан как способ сна, без утверждения об исключительности. | [www.fisheries.noaa.gov](https://www.fisheries.noaa.gov/feature-story/11-cool-facts-about-whales-dolphins-and-porpoises) |
| SHK-136 | A | Наблюдение отделено от предполагаемой защитной функции, общий обзор заменён исследованием этой популяции. | [pmc.ncbi.nlm.nih.gov](https://pmc.ncbi.nlm.nih.gov/articles/PMC1157020/) |
| SHK-138 | A | Дистанция отнесена к части популяции. Источник охватывает и маршрут, и смену поколений. | [www.fws.gov](https://www.fws.gov/species/monarch-danaus-plexippus) |
| SHK-SP-004 | A | Названы изученный вид и доля эритроцитов, до сна находившихся в кровотоке. | [pratt.duke.edu](https://pratt.duke.edu/news/glassfrogs-hide-red-blood-cells-their-liver-become-transparent/) |
| SHK-SP-005 | A | Названы эксперимент, условия и срок экспозиции, галерея заменена отчётом ESA. | [www.esa.int](https://www.esa.int/Science_Exploration/Human_and_Robotic_Exploration/Research/Tiny_animals_survive_exposure_to_space), [Jönsson и соавт.](https://pubmed.ncbi.nlm.nih.gov/18786368/) |
| SHK-SP-006 | A | Видео заменено открытой статьёй об охоте и прицеливании рыбы-брызгуна. | [pmc.ncbi.nlm.nih.gov](https://pmc.ncbi.nlm.nih.gov/articles/PMC11147504/) |
| SHK-018 | A | «Самая быстрая» уточнено до орбитальной скорости. | [science.nasa.gov](https://science.nasa.gov/mercury/facts/) |
| SHK-021 | A | Вместо гипотетического плавания приведено измеряемое сравнение и значение JPL. | [ssd.jpl.nasa.gov](https://ssd.jpl.nasa.gov/planets/phys_par.html) |
| SHK-068 | A | Указано первое подтверждённое наблюдение, без отождествления с более ранними отметинами. | [science.nasa.gov](https://science.nasa.gov/solar-system/planets/jupiter/jupiters-great-red-spot-getting-taller-as-it-shrinks/) |
| SHK-140 | A | Указанный размерный диапазон относится к большинству частиц. | [science.nasa.gov](https://science.nasa.gov/saturn/facts/) |
| SHK-SP-008 | A | Область наблюдений ограничена южной полярной зоной, описанной NASA. | [science.nasa.gov](https://science.nasa.gov/resource/carbon-dioxide-snowfall-on-mars/) |
| SHK-SP-009 | A | Заряд поверхности отделён от гипотезы о движении пыли. Наблюдения LADEE не подтвердили видимого облака из такой пыли. | [science.nasa.gov](https://science.nasa.gov/moon/solar-wind/), [NASA, результаты LADEE](https://www.nasa.gov/general/what-is-ladee-the-lunar-atmosphere-and-dust-environment-explorer/) |
| SHK-079 | A | Сохранено различие магмы и лавы. Ссылка ведёт на доступный материал USGS. | [www.usgs.gov](https://www.usgs.gov/media/audio/what-difference-between-magma-and-lava) |
| SHK-112 | A | Плавучесть связана с удерживаемым в порах газом. Добавлено объяснение исследователей UC Berkeley. | [vcresearch.berkeley.edu](https://vcresearch.berkeley.edu/news/how-x-rays-helped-solve-mystery-floating-rocks) |
| SHK-154 | A | Убрано чрезмерное обобщение на частицы космического происхождения. | [science.nasa.gov](https://science.nasa.gov/science-research/earth-science/earths-magnetosphere-protecting-our-planet-from-harmful-space-energy/) |
| SHK-SP-010 | A | Определимый признак бассейна заменил утверждение о почти полном отсутствии смешивания. | [oceanexplorer.noaa.gov](https://oceanexplorer.noaa.gov/multimedia/daily-image-media-20200720/) |
| SHK-SP-011 | A | Источник заменён открытым текстом авторов экспериментальной работы. Столкновения частиц описаны как один из механизмов электризации вблизи жерла. | [arxiv.org](https://arxiv.org/abs/2105.14400), [Cimarelli и соавт., авторский доклад](https://meetingorganizer.copernicus.org/EGU2014/EGU2014-9004.pdf) |
| SHK-032 | A | Музейная энциклопедия подтверждает год, изобретателя и использование плоского камня. | [cameo.mfa.org](https://cameo.mfa.org/wiki/Lithograph_stone) |
| SHK-037 | A | Идентифицировано немецкое издание, которое каталог Баварской академии наук относит к 1462 году. Зафиксированы ксилографии и наборный текст. Для датировки сохранено «около». | [KdiH, карточка издания](https://kdih.badw.de/datenbank/druck/16/0/a), [USTC, библиография издания](https://www.ustc.ac.uk/editions/740115), [Библиотека Конгресса, описание техники](https://www.loc.gov/item/2021666795/) |
| SHK-038 | A | Уточнены печать на бумаге и роль цилиндра с полотном. | [www.ub.edu](https://www.ub.edu/artsgrafiques/sites/default/files/base%20de%20dades/the_rebirth_of_lithographic_printing.pdf) |
| SHK-039 | A | Источник описывает демонстрацию, авторов и принцип фотонабора. | [www.invent.org](https://www.invent.org/inductees/louis-marius-moyroud) |
| SHK-051 | A | Доступный каталог Smithsonian подтверждает хрупкость камня и необходимость равномерного прижима. | [amhistory.si.edu](https://amhistory.si.edu/docs/harris_printing_presses_graphic_arts_2_1996.pdf) |
| SHK-052 | A | Дата и портативность отнесены к скребковым прессам. | [amhistory.si.edu](https://amhistory.si.edu/docs/harris_printing_presses_graphic_arts_2_1996.pdf) |
| SHK-053 | A | Подробности переноса взяты из каталога 1892 года. Убрано обобщение о хранении изображений. | [www.mfa.org](https://www.mfa.org/beyond-the-gallery/sylvester-koehler-exploring-print-history/print-history-in-1892-catalogue) |
| SHK-054 | A | День выпуска и портреты сверены с USPS, добавлены номиналы. | [facts.usps.com](https://facts.usps.com/1847-2/) |
| SHK-055 | A | Уточнён обычный способ отделения. Появление перфорации подтверждает история выпуска с письмом типографии, применение ножниц также документирует USPS. | [facts.usps.com](https://facts.usps.com/1847-2/), [К. Чейз, история выпуска и воспроизведённое письмо типографии](https://d2jf3tgwe889fp.cloudfront.net/wp-content/uploads/2014/02/CL-TP-CHASE-3c-U-S-1851-1857-%2B-8-pp-Bookmarked.pdf) |
| SHK-056 | A | Репринт даёт 11 декабря 1854 года для заявки и 8 июня 1855 года для выдачи. Эшбрук описывает переделку машины для прорезей в перфоратор. Письмо типографии и музейная карточка подтверждают применение в США в 1857 году. | [Репринт патента, печатная с. 169](https://www.stormthecastle.com/stamp-collecting/free-books/CHASE-3c-U-S-1851-1857-%2B-8-pp-Bookmarked.pdf#page=177), [National Postal Museum, станок](https://postalmuseum.si.edu/collections/object-spotlight/early-rotary-perforation-machine), [Эшбрук, описание переделки](https://www.stormthecastle.com/stamp-collecting/free-books/ASHBROOK-The-U-S-1-cent-stamp-of-1851-1857-Volume-II-Bookmarked.pdf), [USPCS, выпуск 1857 года](https://www.uspcs.org/stamps-covers/uspod-issued-adhesives/the-1851-1860-issue/1851-3c-issue/) |
| SHK-057 | A | Описание музейного пробного оттиска подтверждает обе технологии. Открытая карточка выпуска Scott 1331–1332 независимо указывает тот же способ печати. Текст ограничен конкретным выпуском. | [Карточка выпуска](https://www.mysticstamp.com/1331-32-1967-5c-accomplishments-in-space/), [National Postal Museum, пробный оттиск и описание](https://postalmuseum.si.edu/exhibition/stamps-take-flight-creating-america%E2%80%99s-stamps-two-in-one-stamps/space-twins) |
| SHK-058 | A | USPS подтверждает дату и сюжет. Устройство самоклеящейся марки описано в каталоге Collectors Club of Chicago. | [about.usps.com](https://about.usps.com/who/profile/history/christmas-holiday-stamps.htm), [Collectors Club of Chicago, самоклеящаяся марка](https://www.collectorsclubchicago.org/no-5-pressure-sensitive-u-s-stamps/) |
| SHK-115 | A | Уточнены вид марки и значение даты. Источник заменён на статью музея Королевского монетного двора. | [www.royalmintmuseum.org.uk](https://www.royalmintmuseum.org.uk/journal/guest-articles/penny-black) |
| SHK-116 | A | Музей подтверждает портрет и 240 позиций на форме. | [www.royalmintmuseum.org.uk](https://www.royalmintmuseum.org.uk/journal/guest-articles/penny-black) |
| SHK-117 | A | Уточнены тариф по весу и предоплата. Образовательный PDF Smithsonian и протокол британского парламента подтверждают замысел и год. Весовой принцип также описан в материалах британского Postal Museum. | [postalmuseum.si.edu](https://postalmuseum.si.edu/sites/default/files/education/pdfs/design-it-lesson-1.pdf), [Hansard, тариф по весу и предоплата](https://hansard.parliament.uk/Commons/1839-07-05/debates/82263deb-96b6-42f5-af06-fad86a93c639/CommonsChamber) |
| SHK-118 | A | Указаны конкретный эксперимент и его участники. | [xerox.com](https://xerox.com/downloads/dl/usa/en/innovation/innovation_storyofxerography.pdf) |
| SHK-119 | A | «Представили» отделяет показ аппарата от начала коммерческих поставок. | [xerox.com](https://xerox.com/downloads/dl/usa/en/innovation/innovation_storyofxerography.pdf) |
| SHK-120 | A | История CHM разделяет идею, переход в лабораторию и создание принтера. | [www.computerhistory.org](https://www.computerhistory.org/revolution/story/351) |
| SHK-121 | A | Карточка музейного экземпляра Powerhouse подтверждает набор прописными и QWERTY. Начало продаж в 1874 году сверено с каталогом Smithsonian. Powerhouse отдельно датирует начало производства 1873 годом. | [Powerhouse, карточка экземпляра](https://collection.powerhouse.com.au/object/238772), [Smithsonian, дата выхода на рынок](https://www.si.edu/object/sholes-gildden-type-writer%3Anmah_850542), [The Henry Ford, модель 1874–1876 годов](https://www.thehenryford.org/collections/explore/artifact/56152) |
| SHK-122 | A | Уточнены дата, место и вид штрихкода. Добавлена хронология GS1. | [support.gs1.org](https://support.gs1.org/support/solutions/articles/43000734073-gs1-historical-timeline) |
| SHK-156 | A | Уточнено, что число 63 относится к непустым комбинациям. | [www.rnib.org.uk](https://www.rnib.org.uk/living-with-sight-loss/education-and-learning/braille-tactile-codes/braille-through-the-years-past-present-and-future/) |
| SHK-158 | A | Уточнено, какое событие произошло 24 мая, и сохранён вклад Вейла. | [www.nps.gov](https://www.nps.gov/articles/000/the-transcontinental-telegraph.htm) |
| SHK-159 | A | Дата музейного образца отделена от истории клея и коммерческого выпуска. | [www.post-it.com](https://www.post-it.com/3M/en_US/post-it/contact-us/about-us/), [3M, клей и 1968 год](https://www.3m.com/3M/en_US/consumer-us/stories/full-story/?storyid=e9f444d3-a5c5-46f1-a34b-082ff275aa7d), [3M, выпуск в 1980 году](https://www.3m.com/3M/en_US/about-3m/history/) |
| SHK-161 | A | Сохранена традиционная атрибуция и добавлена оговорка о более ранней бумаге. PDF с 404 заменён. | [bioresources.cnr.ncsu.edu](https://bioresources.cnr.ncsu.edu/resources/on-paper-a-celebration-of-two-millennia-of-the-work-and-craft-of-papermakers/) |
| SHK-SP-013 | A | Дата и детали сверены с коллекцией Harvard. Сохранён смысл буквальной шутки. | [chsi.harvard.edu](https://chsi.harvard.edu/harvard-ibm-mark-1-language) |
| SHK-SP-014 | A | Уточнено название разработчика на момент создания, сохранены две цели разработки. | [www.denso-wave.com](https://www.denso-wave.com/en/adcd/info/detail__201007-01.html) |

## Повторная проверка 26 исходных ссылок

Для каждого из этих адресов подобран источник в RC. Код ответа, тайм-аут или отклонение запроса характеризуют доступ из среды аудита. Обозначение 404 относится к конкретному запросу. Ручная проверка ниже касается выбранных адресов RC.

| Адрес в аудите | Результат исходной проверки | ID и используемые ссылки RC |
| --- | --- | --- |
| [И006](https://www.si.edu/object/how-fish-sharp-shoots-its-prey-spit%3Ayt_A_yscU47ES0) | HTTP 403 | [SHK-SP-006](https://pmc.ncbi.nlm.nih.gov/articles/PMC11147504/) |
| [И011](https://volcanoes.usgs.gov/volcanic_ash/lightning.html) | HTTP 403 | [SHK-SP-011](https://arxiv.org/abs/2105.14400) |
| [И013](https://americanhistory.si.edu/collections/object/nmah_334663) | HTTP 500 | [SHK-SP-013](https://chsi.harvard.edu/harvard-ibm-mark-1-language) |
| [И016](https://postalmuseum.si.edu/exhibition/stamps-take-flight-creating-america%E2%80%99s-stamps/the-lure-of-lithography) | Доступ отклонён | [SHK-001](https://nepis.epa.gov/Exe/ZyPURL.cgi?Dockey=P1009O71.TXT), [SHK-002](https://nepis.epa.gov/Exe/ZyPURL.cgi?Dockey=P1009O71.TXT), [SHK-003](https://helpx.adobe.com/indesign/desktop/print/ink-and-color-management/process-colors-cmyk-overview.html) |
| [И024](https://www.aoml.noaa.gov/outreach/bubbles/C_seahorse_bubble.pdf) | Нет копии в веб-инструменте | [SHK-014](https://www.floridamuseum.ufl.edu/discover-fish/species-profiles/lined-seahorse/) |
| [И025](https://www.si.edu/object/8-mind-boggling-facts-about-octopus%3Ayt_qeP2uWZt3fg) | HTTP 403 | [SHK-015](https://caseagrant.ucsd.edu/seafood-profiles/giant-pacific-octopus) |
| [И035](https://americanhistory.si.edu/collections/object-groups/printing-presses/lithographic-presses) | HTTP 500 | [SHK-032](https://cameo.mfa.org/wiki/Lithograph_stone), [SHK-038](https://www.ub.edu/artsgrafiques/sites/default/files/base%20de%20dades/the_rebirth_of_lithographic_printing.pdf) |
| [И039](https://postalmuseum.si.edu/exhibition/america%E2%80%99s-mailing-industry-industry-segments/printing-and-printers) | Доступ отклонён | [SHK-039](https://www.invent.org/inductees/louis-marius-moyroud) |
| [И043](https://postalmuseum.si.edu/exhibition/stamps-take-flight-creating-america%E2%80%99s-stamps/full-color-gravure) | Доступ отклонён | [SHK-048](https://www.epa.gov/sites/default/files/2020-11/documents/c4s09-2.pdf), [SHK-049](https://www.epa.gov/sites/default/files/2020-11/documents/c4s09-2.pdf) |
| [И045](https://www.americanhistory.si.edu/collections/object-groups/printing-presses/lithographic-presses) | HTTP 500 | [SHK-051](https://amhistory.si.edu/docs/harris_printing_presses_graphic_arts_2_1996.pdf), [SHK-052](https://amhistory.si.edu/docs/harris_printing_presses_graphic_arts_2_1996.pdf), [SHK-053](https://www.mfa.org/beyond-the-gallery/sylvester-koehler-exploring-print-history/print-history-in-1892-catalogue) |
| [И046](https://postalmuseum.si.edu/us-postal-stamps) | Доступ отклонён | [SHK-054](https://facts.usps.com/1847-2/) |
| [И047](https://postalmuseum.si.edu/collections/object-spotlight/early-rotary-perforation-machine) | Доступ отклонён | [SHK-055](https://facts.usps.com/1847-2/), [SHK-056](https://www.stormthecastle.com/stamp-collecting/free-books/CHASE-3c-U-S-1851-1857-%2B-8-pp-Bookmarked.pdf#page=177) |
| [И048](https://postalmuseum.si.edu/exhibition/stamps-take-flight-creating-america%E2%80%99s-stamps/two-in-one-stamps) | Доступ отклонён | [SHK-057](https://www.mysticstamp.com/1331-32-1967-5c-accomplishments-in-space/) |
| [И049](https://postalmuseum.si.edu/the-4th-maynard-sundman-lecture) | Доступ отклонён | [SHK-058](https://about.usps.com/who/profile/history/christmas-holiday-stamps.htm) |
| [И052](https://www.si.edu/spotlight/bats/batfacts) | HTTP 403 | [SHK-061](https://www.nps.gov/subjects/bats/how-bats-fly.htm), [SHK-062](https://www.nps.gov/subjects/bats/echolocation.htm) |
| [И054](https://www.si.edu/es/object/princeps-sammlung-exotischer-schmetterlinge%3Asilgoi_68308) | HTTP 403 | [SHK-064](https://www.floridamuseum.ufl.edu/exhibits/blog/butterfly-moment-how-do-they-taste/) |
| [И064](https://www.usgs.gov/faqs/what-difference-between-magma-and-lava) | Тайм-аут | [SHK-079](https://www.usgs.gov/media/audio/what-difference-between-magma-and-lava) |
| [И088](https://volcanoes.usgs.gov/vsc/glossary/pumice.html) | HTTP 403 | [SHK-112](https://vcresearch.berkeley.edu/news/how-x-rays-helped-solve-mystery-floating-rocks) |
| [И090](https://postalmuseum.si.edu/exhibition/the-queen%E2%80%99s-own-postal-reforms-that-transformed-the-mail/the-worlds-first-postage-stamps) | Доступ отклонён | [SHK-115](https://www.royalmintmuseum.org.uk/journal/guest-articles/penny-black), [SHK-116](https://www.royalmintmuseum.org.uk/journal/guest-articles/penny-black) |
| [И091](https://postalmuseum.si.edu/exhibition/the-queen%E2%80%99s-own/postal-reforms-that-transformed-the-mail) | Доступ отклонён | [SHK-117](https://postalmuseum.si.edu/sites/default/files/education/pdfs/design-it-lesson-1.pdf) |
| [И092](https://www.si.edu/object/nmah_1029106) | HTTP 403 | [SHK-118](https://xerox.com/downloads/dl/usa/en/innovation/innovation_storyofxerography.pdf), [SHK-119](https://xerox.com/downloads/dl/usa/en/innovation/innovation_storyofxerography.pdf) |
| [И093](https://postalmuseum.si.edu/exhibition/america%E2%80%99s-mailing-industry-industry-segments-equipment-manufacturers/xerox) | Доступ отклонён | [SHK-120](https://www.computerhistory.org/revolution/story/351) |
| [И094](https://americanhistory.si.edu/collections/object/nmah_850542) | HTTP 500 | [SHK-121](https://collection.powerhouse.com.au/object/238772) |
| [И095](https://www.si.edu/object/supermarket-scanner%3Anmah_892778) | HTTP 403 | [SHK-122](https://support.gs1.org/support/solutions/articles/43000734073-gs1-historical-timeline) |
| [И099](https://gardens.si.edu/gardens/pollinator-garden/why-what-when-where-who-how-pollination/) | Тайм-аут | [SHK-131](https://content.ces.ncsu.edu/honey-bee-dance-language) |
| [И123](https://thecpi.org.uk/library/PDF/Public/Publications/Fact%20Sheets/FS_History_July2020.pdf) | HTTP 404 | [SHK-161](https://bioresources.cnr.ncsu.edu/resources/on-paper-a-celebration-of-two-millennia-of-the-work-and-craft-of-papermakers/) |

## Финальная сверка источников

Все четыре редакционных замечания закрыты. Для SHK-037, SHK-056 и SHK-121 редакция опирается на прочитанные каталоги и репринт. Для SHK-057 подтверждение в музейном описании пробного оттиска сверено с доступной карточкой выпуска. Прямой доступ к отдельным музейным страницам по-прежнему зависит от сайта и среды, поэтому в коллекциях указаны доступные альтернативы.

Редакционные копии в этой папке сохраняют статус `draft`. Утверждённые сборочные копии используют `status: approved` и `revision: 2`.

SHK-044, SHK-048 и SHK-049 теперь описывают разные стороны глубокой печати. Из SHK-096 убран повтор детали про мозг. Две подтверждённые записи о тираже и материалах Библии Гутенберга оставлены в исходной редакции.

## Проверки

- Проверена структура обеих коллекций. Сохранены 175 уникальных ID в исходном порядке, пять категорий по 32 обычных и три особых факта, все обязательные поля и 15 реплик. Точных повторов текста нет.
- Сверены все 110 записей исходной категории A. Единственное различие — указанная в таблице правка реплики SHK-SP-003. Контрольные суммы двух редакционных и двух лабораторных исходников совпадают со значениями до подготовки RC.
- Штатный валидатор особых фактов прошёл. Штатный загрузчик в `rotation.mjs` принял все 175 записей из RC при локальной подаче JSON без сети и IndexedDB. Модульный набор Шакти прошёл 22 из 22 тестов на прежних лабораторных данных.

### Обычная сборка APE

- Модульные тесты прошли 23 из 23, тесты Spring MVC — 76 из 76. Проверены анонимные GET и HEAD, маршруты под контекстом `/ape`, MIME-типы `text/javascript` и `application/json`.
- Обычный Spring Boot JAR содержит две утверждённые коллекции ревизии 2. Все 175 записей совпадают с финальной редакцией. Проверены отсутствие черновиков, лабораторных классов и SQL-фикстур и отсутствие значений учётных данных в конфигурации приложения.
- В Firefox обычный JAR с параметром `ape.papers.view-mode=v2` прошёл сценарий гостя на одноразовой MySQL 8.0.46. Проверены выдача обычного и особого фактов, граница 100/101, золотистая анимация, биография, сохранение истории при обновлении и выборе филиала, журнал ошибок страницы и число запросов JSON. После итоговой проверки Firefox, JAR и временная MySQL остановлены.
