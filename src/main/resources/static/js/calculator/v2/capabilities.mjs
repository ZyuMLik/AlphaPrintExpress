import {proRollWidths, samePositiveDecimal, standardDefaults} from './standard-order.mjs';

const surfaces = {GLOSSY: 'Глянец', MATTE: 'Матовая'};
const orientations = {AS_GIVEN: 'Исходная', ROTATED_90: 'Поворот на 90°'};
const chromaOrder = ['4+0', '4+4', '4+1', '1+0', '1+1', '0+0'];

export function visibleChroma(options) {
    return chromaOrder.flatMap(code => options.filter(option => option.code === code));
}

export function rollChoices(lamination) {
    if (!['AVAILABLE', 'CONFLICTING'].includes(lamination.catalogStatus)) return [];
    const materials = new Map();
    for (const row of lamination.ordinary) {
        const key = 'ordinary:' + row.surface;
        if (!surfaces[row.surface]) continue;
        if (!materials.has(key)) materials.set(key, {key, label: surfaces[row.surface], rows: [], special: false});
        materials.get(key).rows.push(row);
    }
    for (const row of lamination.special) {
        const key = 'special:' + row.materialKey;
        if (!materials.has(key)) materials.set(key, {key, label: row.name, rows: [], special: true});
        materials.get(key).rows.push(row);
    }
    return [...materials.values()];
}

const catalogMessages = {
    AVAILABLE: '',
    UNKNOWN: 'Доступность рулонов не подтверждена.',
    EMPTY: 'В каталоге нет рулонов.',
    CONFLICTING: 'Каталог рулонов требует проверки. Показаны согласованные позиции.'
};

const decimal = value => String(value).replace('.', ',');
const mm = value => decimal(value) + ' мм';
const sheetSize = sheet => sheet.width + ' × ' + mm(sheet.height);

export function filmWidths(material, row) {
    if (material.special) {
        return {physical: [row.physicalWidthMm], standardAvailable: true,
            tariffMappingMissing: row.tariffMappingStatus === 'NOT_CONFIGURED'};
    }
    return {physical: row.physicalWidthsMm, standardAvailable: row.standardProductionWidthAvailable,
        production: row.standardProductionWidthMm,
        commercial: samePositiveDecimal(row.standardBasisWidthMm, row.standardProductionWidthMm) ? null : row.standardBasisWidthMm};
}

function rollCandidate(choices, intent) {
    const material = choices.find(group => group.key === intent?.materialKey);
    const row = material?.rows.find(candidate =>
        candidate.thicknessMicrons === intent.thicknessMicrons
        && (!material.special || samePositiveDecimal(candidate.physicalWidthMm, intent.physicalWidthMm)));
    return {material, row};
}

export function resolveRollSelection(choices, intent, manualWidth) {
    if (!intent) return {kind: 'NONE', status: 'CONFIRMED'};
    const {material, row} = rollCandidate(choices, intent);
    const confirmed = row && (manualWidth === undefined
        ? material.special || row.standardProductionWidthAvailable
        : proRollWidths(material, row).some(width => samePositiveDecimal(width.value, manualWidth)));
    return {kind: 'ROLL', status: confirmed ? 'CONFIRMED' : 'UNCONFIRMED',
        intent, material, row: confirmed ? row : undefined};
}

export function attachCapabilities(root, changed) {
    const byId = id => root.querySelector('#cv2-' + id);
    const priceLists = [...root.querySelectorAll('input[name="priceList"]')];
    const pro = root.querySelector('input[name="mode"][value="PRO"]');
    const standard = root.querySelector('input[name="mode"][value="STANDARD"]');
    const chroma = byId('chroma');
    const finishing = [...root.querySelectorAll('[data-operation]')];
    const status = byId('capabilities-status');
    const technology = byId('technology');
    const defaults = byId('technology-values');
    const roll = root.querySelector('input[name="lamination"][value="ROLL"]');
    const noRoll = root.querySelector('input[name="lamination"][value="NONE"]');
    const materials = byId('film-materials');
    const thickness = byId('film-thickness');
    const filmInfo = byId('film-info');
    let ready = false;
    let filmChoices = [];
    let rollIntent = null;
    let initialAccess = true;
    let manualWidth;
    let allowsManualWidth = false;
    let selectedChroma = standardDefaults.chroma;
    let availableChroma;

    chroma.addEventListener('change', event => { selectedChroma = event.target.value; });

    const laminationSelection = () => resolveRollSelection(filmChoices, rollIntent, manualWidth);
    roll.addEventListener('change', () => {
        rollIntent = {};
        renderFilms();
    });
    noRoll.addEventListener('change', () => {
        rollIntent = null;
        renderFilms();
    });

    function element(tag, text, className) {
        const node = root.ownerDocument.createElement(tag);
        node.textContent = text;
        if (className) node.className = className;
        return node;
    }

    function chip(text, selected, disabled, choose) {
        const button = element('button', text, 'cv2-chip');
        button.type = 'button';
        button.disabled = disabled;
        button.setAttribute('aria-pressed', String(selected));
        button.addEventListener('click', choose);
        return button;
    }

    function renderChroma(options) {
        const visible = visibleChroma(options);
        chroma.replaceChildren(...visible.map(({code, label}) => {
            const item = element('label', '');
            const radio = element('input', '');
            radio.type = 'radio';
            radio.name = 'chroma';
            radio.value = code;
            radio.checked = code === selectedChroma;
            const face = element('span', '', 'cv2-ink-choice');
            const color = code.startsWith('4');
            const icon = element('span', '', color ? 'cv2-cmyk' : code === '0+0' ? 'cv2-ink cv2-ink-empty' : 'cv2-ink');
            icon.setAttribute('aria-hidden', 'true');
            if (color) for (let i = 0; i < 4; i++) icon.append(element('i', ''));
            if (label !== code) radio.setAttribute('aria-label', code + ' — ' + label);
            face.append(icon, element('span', code));
            item.append(radio, face);
            return item;
        }));
    }

    function renderFinishing(options) {
        for (const item of finishing) {
            const input = item.querySelector('input');
            const kind = input.type === 'checkbox' ? 'BINARY' : 'NON_NEGATIVE_INTEGER';
            const option = options?.find(row => row.operation === input.name && row.quantityKind === kind);
            if (option) {
                item.querySelector('[data-operation-label]').textContent = option.label;
                const unit = item.querySelector('small');
                if (unit) unit.textContent = option.unit;
            }
        }
    }

    function renderFilms() {
        const {status, material, row: selectedRow} = laminationSelection();
        const {row: intendedRow} = rollCandidate(filmChoices, rollIntent);
        const ordinary = [];
        const special = [];
        for (const group of filmChoices) {
            (group.special ? special : ordinary).push(chip(group.label, group === material, !ready, () => {
                if (rollIntent?.materialKey !== group.key) {
                    rollIntent = {materialKey: group.key, label: group.label};
                }
                renderFilms();
                const groupButtons = group.special ? materials.querySelector('details').querySelectorAll('button')
                    : materials.querySelectorAll(':scope > button');
                [...groupButtons].find(button => button.getAttribute('aria-pressed') === 'true')
                    ?.focus({preventScroll: true});
                changed();
            }));
        }
        const open = materials.querySelector('details')?.open;
        materials.replaceChildren(...ordinary);
        if (special.length) {
            const group = element('details', '', 'cv2-special-films');
            group.open = Boolean(open || material?.special);
            group.append(element('summary', 'Специальные материалы'));
            const list = element('div', '', 'cv2-chips');
            list.append(...special);
            group.append(list);
            materials.append(group);
        }

        const rows = material?.rows ?? [];
        thickness.replaceChildren(...rows.map((row, index) => {
            const width = filmWidths(material, row);
            const selectable = width.standardAvailable || (allowsManualWidth && proRollWidths(material, row).length);
            return chip(String(row.thicknessMicrons), (allowsManualWidth ? intendedRow : selectedRow) === row, !ready || !selectable, () => {
                rollIntent = {materialKey: material.key, label: material.label,
                    thicknessMicrons: row.thicknessMicrons, physicalWidthMm: row.physicalWidthMm};
                renderFilms();
                thickness.children[index]?.focus({preventScroll: true});
                changed();
            });
        }));
        if (selectedRow && material) {
            const width = filmWidths(material, selectedRow);
            const parts = ['Физические рулоны: ' + width.physical.map(mm).join(', ') + '.'];
            if (width.production) parts.push('Для производства в Standard: ' + mm(width.production) + '.');
            if (width.commercial) parts.push('Условная коммерческая ширина: ' + mm(width.commercial) + '.');
            if (width.tariffMappingMissing) parts.push('Тарифное соответствие материала уточняется.');
            filmInfo.textContent = parts.join(' ');
        } else if (status === 'UNCONFIRMED' && rollIntent.label &&
            (!material || rollIntent.thicknessMicrons !== undefined)) {
            const gauge = rollIntent.thicknessMicrons === undefined ? '' : ', ' + rollIntent.thicknessMicrons + ' мкм';
            filmInfo.textContent = 'Выбранная ламинация «' + rollIntent.label + '»' + gauge +
                ' не подтверждена. Дождитесь обновления каталога или уточните выбор.';
        } else if (material) {
            filmInfo.textContent = rows.some(row => !filmWidths(material, row).standardAvailable)
                ? 'Неактивные толщины без физического рулона нужной ширины для Standard.' : 'Выберите толщину.';
        } else {
            filmInfo.textContent = 'Выберите материал.';
        }
    }

    return {
        laminationSelection,
        rollCandidate: () => rollCandidate(filmChoices, rollIntent),
        setManualWidth(value, allowed) {
            if (manualWidth === value && allowsManualWidth === allowed) return;
            manualWidth = value;
            allowsManualWidth = allowed;
            renderFilms();
        },
        chromaSelection: () => selectedChroma,
        reset() {
            selectedChroma = standardDefaults.chroma;
            if (availableChroma) renderChroma(availableChroma);
            else chroma.querySelectorAll('input').forEach(input => { input.checked = false; });
            rollIntent = null;
            noRoll.checked = true;
            const special = materials.querySelector('details');
            if (special) special.open = false;
            renderFilms();
        },
        render(state) {
            ready = state.status === 'ready';
            status.textContent = {
                loading: 'Загрузка технологических возможностей…',
                refreshing: 'Обновление технологических возможностей…',
                error: 'Технологические возможности недоступны. Повторите загрузку.'
            }[state.status] ?? '';
            const data = ready ? state.data : null;
            const proAllowed = data?.modes.some(item => item.mode === 'PRO');
            pro.disabled = !proAllowed;
            byId('pro-note').textContent = data && !proAllowed ? 'Режим Pro недоступен для текущего доступа.' : '';
            standard.disabled = !data?.modes.some(item => item.mode === 'STANDARD');
            if (initialAccess && data) {
                standard.checked = !standard.disabled;
                const preferred = priceLists.find(input => input.value === standardDefaults.priceList);
                preferred.checked = data.priceLists.includes(preferred.value);
                initialAccess = false;
            }
            for (const input of priceLists) {
                input.disabled = !data?.priceLists.includes(input.value);
            }
            availableChroma = data?.chromaOptions;
            if (availableChroma) renderChroma(availableChroma);
            else chroma.querySelectorAll('input').forEach(input => { input.disabled = true; });
            renderFinishing(data?.finishingOperations);

            filmChoices = data ? rollChoices(data.lamination) : [];
            roll.disabled = !ready || !filmChoices.length;
            byId('roll-catalog-status').textContent = data
                ? (catalogMessages[data.lamination.catalogStatus] ||
                    (!filmChoices.length ? 'Подходящих вариантов рулонной ламинации нет.' : ''))
                : '';
            byId('roll-sides').textContent = data && filmChoices.length ? 'Сторон ламинации: ' + data.lamination.sides : '';
            renderFilms();

            technology.hidden = !data;
            if (!data) return;
            const settings = data.defaults;
            const long = data.longSheet;
            const fields = [
                ['Основной лист', sheetSize(settings.sheetMm)],
                ['Длинный лист', sheetSize(settings.longSheetMm)],
                ['Интервал', mm(settings.standardCutIntervalMm) + ' · визитки ' + mm(settings.businessCardCutIntervalMm)],
                ['Номинальные вылеты', mm(settings.nominalBleedMm)],
                ['Ориентации изделия', settings.productOrientations.map(value => orientations[value] ?? value).join(' · ') || '—'],
                ['Подача рулона', settings.laminationFeedPolicy === 'SHORT_EDGE_FIRST' ? 'Короткой стороной'
                    : settings.laminationFeedPolicy === 'LONG_EDGE_FIRST' ? 'Длинной стороной' : '—'],
                ['Коэффициент листа свыше ' + mm(long.thresholdMm),
                    decimal(long.smallRunMultiplier) + ' до ' + long.smallRunMaximumSheets + ' листов включительно · ' +
                    decimal(long.largeRunMultiplier) + ' далее']
            ];
            if (settings.sheetSelectionPolicy === 'PRIMARY_THEN_LONG_IF_DOES_NOT_FIT') {
                fields[1][1] += ' · если изделие не помещается на основном';
            }
            defaults.replaceChildren(...fields.map(([label, value]) => {
                const row = element('div', '');
                row.append(element('dt', label), element('dd', value));
                return row;
            }));
        }
    };
}
