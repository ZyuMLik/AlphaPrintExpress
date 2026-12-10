import {standardDefaults} from './standard-order.mjs';

const normalize = value => value.toLowerCase().replaceAll('ё', 'е');

export function searchPaper(materials, query) {
    const tokens = normalize(query).split(/[\s\p{Dash_Punctuation}\u2212]+/u).filter(Boolean);
    const numbers = tokens.filter(token => /^[0-9]+$/.test(token)).map(Number);
    const words = tokens.filter(token => !/^[0-9]+$/.test(token));

    return materials.flatMap(material => {
        if (!words.every(word => normalize(material.name).includes(word))) return [];
        const densities = numbers.length
            ? material.densities.filter(group => numbers.every(number => group.densityGsm === number))
            : material.densities;
        if (!densities.length) return [];
        return [{material, matchedDensity: numbers.length ? densities[0].densityGsm : null}];
    });
}

const densityGroup = (material, density) => material?.densities.find(group => group.densityGsm === density);

export function paperNeedsReview(group) {
    if (!group) return false;
    if (group.requiresPriceListReview) return true;
    if (!group.ambiguous) return false;
    // Treat Unicode whitespace as equivalent only when checking whether labels can be distinguished.
    const labels = group.positions.map(row =>
        (row.historicalFormatLabel ?? '').replace(/\p{White_Space}+/gu, ' ').replace(/^ | $/g, ''));
    return labels.includes('') || new Set(labels).size !== labels.length;
}

export function choosePaperDensity(material, density, key = null) {
    const group = densityGroup(material, density);
    if (!group) return {name: material.name, density: null, key: null};
    const position = group.ambiguous
        ? group.positions.find(candidate => candidate.positionKey === key)
        : group.positions[0];
    return {name: material.name, density, key: paperNeedsReview(group) ? null : position?.positionKey ?? null};
}

export function choosePaperMaterial(material, matchedDensity, previousDensity) {
    const density = matchedDensity ?? densityGroup(material, previousDensity)?.densityGsm ??
        (material.densities.length === 1 ? material.densities[0].densityGsm : null);
    return choosePaperDensity(material, density);
}

export function defaultPaperChoice(materials) {
    const matches = materials.filter(row => row.name === standardDefaults.paperName);
    if (matches.length !== 1) return null;
    const group = densityGroup(matches[0], standardDefaults.paperDensity);
    if (!group || group.ambiguous || group.positions.length !== 1 || paperNeedsReview(group)) return null;
    return choosePaperDensity(matches[0], standardDefaults.paperDensity);
}

export function reconcilePaperSelection(previous, next, choice) {
    if (!choice.name) return {choice, changed: false};
    const material = next.find(row => row.name === choice.name);
    const group = densityGroup(material, choice.density);
    if (!material || choice.density !== null && !group) {
        return {choice: {name: material?.name ?? null, density: null, key: null}, changed: true};
    }
    if (choice.key) {
        const old = densityGroup(previous.find(row => row.name === choice.name), choice.density);
        const oldRow = old?.positions.find(row => row.positionKey === choice.key);
        const newRow = group.positions.find(row => row.positionKey === choice.key);
        if (!oldRow || !newRow || paperNeedsReview(group) ||
            (group.ambiguous && !old.ambiguous) ||
            oldRow.historicalFormatLabel !== newRow.historicalFormatLabel) {
            return {choice: {...choice, key: null}, changed: true};
        }
    }
    return {choice, changed: false};
}

export function attachPaperPicker(root, changed) {
    const byId = id => root.querySelector('#cv2-' + id);
    const picker = byId('paper-picker');
    const trigger = picker.querySelector('summary');
    const search = byId('paper-search');
    const options = byId('paper-options');
    const none = byId('paper-no-matches');
    const densities = byId('paper-densities');
    const positions = byId('paper-positions');
    const hint = byId('paper-selection-note');
    const name = byId('paper-name');
    const status = byId('paper-status');
    let materials = [];
    let choice = {name: null, density: null, key: null};
    let stale = false;
    let ready = false;
    let catalogSettled = false;
    let defaultPending = true;
    let matches = [];
    let active = -1;
    let returnedFromSelection = false;

    function select(next, focusGroup, index) {
        defaultPending = false;
        choice = next;
        stale = false;
        renderSelection();
        focusGroup?.children[index]?.focus({preventScroll: true});
        changed();
    }

    function applyDefault() {
        if (!catalogSettled || !defaultPending) return;
        defaultPending = false;
        if (!choice.name) choice = defaultPaperChoice(materials) ?? choice;
    }

    function button(text, selected, action) {
        const element = root.ownerDocument.createElement('button');
        element.type = 'button';
        element.className = 'cv2-chip';
        element.textContent = text;
        element.disabled = !ready;
        element.setAttribute('aria-pressed', String(selected));
        element.addEventListener('click', action);
        return element;
    }

    function renderSelection() {
        const material = materials.find(row => row.name === choice.name);
        name.textContent = material?.name ?? 'Выбрать материал';
        const group = densityGroup(material, choice.density);
        densities.replaceChildren(...(material?.densities ?? []).map((item, index) =>
            button(String(item.densityGsm), choice.density === item.densityGsm,
                () => select(choosePaperDensity(material, item.densityGsm), densities, index))));
        positions.replaceChildren();
        const requiresReview = paperNeedsReview(group);
        const distinguishable = group?.ambiguous && !requiresReview;
        positions.hidden = !distinguishable;
        if (distinguishable) {
            positions.append(...group.positions.map((row, index) =>
                button(row.historicalFormatLabel, row.positionKey === choice.key,
                    () => select(choosePaperDensity(material, group.densityGsm, row.positionKey), positions, index))));
        }
        hint.textContent = requiresReview ? 'Позиции нельзя однозначно различить. Требуется проверка прайса.'
            : stale ? 'Прайс изменился. Уточните материал, плотность или тарифную позицию.'
            : distinguishable && !choice.key ? 'Выберите тарифную позицию по метке формата.'
            : material && !group ? 'Выберите плотность.' : '';
    }

    function highlight(index) {
        if (active >= 0) options.children[active]?.classList.remove('cv2-option-active');
        active = index;
        const row = options.children[active];
        if (row) {
            row.classList.add('cv2-option-active');
            search.setAttribute('aria-activedescendant', row.id);
            const bounds = row.getBoundingClientRect();
            const list = options.getBoundingClientRect();
            if (bounds.top < list.top) options.scrollTop += bounds.top - list.top;
            else if (bounds.bottom > list.bottom) options.scrollTop += bounds.bottom - list.bottom;
        } else {
            search.removeAttribute('aria-activedescendant');
        }
    }

    function showResults() {
        matches = ready ? searchPaper(materials, search.value) : [];
        highlight(-1);
        options.replaceChildren(...matches.map(({material, matchedDensity}, index) => {
            const row = root.ownerDocument.createElement('li');
            row.id = 'cv2-paper-option-' + index;
            row.setAttribute('role', 'option');
            row.setAttribute('aria-selected', String(material.name === choice.name));
            const label = root.ownerDocument.createElement('span');
            label.textContent = material.name;
            const densities = root.ownerDocument.createElement('small');
            const grams = matchedDensity ?? material.densities.map(group => group.densityGsm).join(', ');
            densities.textContent = grams + ' г/м²';
            row.append(label, densities);
            row.addEventListener('mousedown', event => event.preventDefault());
            row.addEventListener('click', () => applyMatch(index));
            return row;
        }));
        none.hidden = !ready || matches.length > 0;
    }

    function close(refocus) {
        picker.open = false;
        if (refocus) trigger.focus({preventScroll: true});
    }

    function applyMatch(index) {
        const match = matches[index];
        if (!ready || !match) return;
        select(choosePaperMaterial(match.material, match.matchedDensity, choice.density));
        close(true);
        returnedFromSelection = true;
    }

    // Enter submits while focus is still here from a selection. Tab and native activation restore the opener.
    const clearSelectionFocus = () => { returnedFromSelection = false; };
    trigger.addEventListener('blur', clearSelectionFocus);
    trigger.addEventListener('click', clearSelectionFocus);
    picker.addEventListener('toggle', () => {
        search.setAttribute('aria-expanded', String(picker.open));
        if (picker.open) {
            search.value = '';
            showResults();
            if (ready) search.focus({preventScroll: true});
        }
    });
    search.addEventListener('input', showResults);
    picker.addEventListener('keydown', event => {
        if (!picker.open) return;
        if (event.key === 'Escape') {
            event.preventDefault();
            close(true);
        } else if (event.target === search && ['ArrowDown', 'ArrowUp', 'Enter'].includes(event.key)) {
            event.preventDefault();
            if (!matches.length) return;
            if (event.key === 'Enter') {
                if (event.repeat) return;
                applyMatch(active >= 0 ? active : matches.length === 1 ? 0 : -1);
            } else {
                const next = event.key === 'ArrowDown' ? Math.min(active + 1, matches.length - 1)
                    : active < 0 ? matches.length - 1 : Math.max(active - 1, 0);
                highlight(next);
            }
        }
    });
    root.ownerDocument.addEventListener('click', event => {
        if (picker.open && !picker.contains(event.target)) close(false);
    });

    return {
        reset() {
            clearSelectionFocus();
            close(false);
            search.value = '';
            highlight(-1);
            choice = {name: null, density: null, key: null};
            stale = false;
            defaultPending = true;
            applyDefault();
            renderSelection();
        },
        render(state) {
            const wasReady = ready;
            ready = state.status === 'ready';
            catalogSettled = ready || state.status === 'empty';
            if (catalogSettled) {
                const next = state.data.materials;
                const reconciled = reconcilePaperSelection(materials, next, choice);
                choice = reconciled.choice;
                stale ||= reconciled.changed;
                materials = next;
                applyDefault();
            }
            search.disabled = !ready;
            status.textContent = {
                loading: 'Загрузка каталога бумаги…',
                refreshing: 'Обновление каталога бумаги…',
                error: 'Справочник бумаги недоступен. Повторите загрузку.',
                empty: 'Каталог бумаги пуст.'
            }[state.status] ?? '';
            renderSelection();
            if (picker.open) {
                showResults();
                if (!wasReady && ready && root.ownerDocument.activeElement === trigger) {
                    search.focus({preventScroll: true});
                }
            }
        },
        selection() {
            return ready && choice.key ? {positionKey: choice.key, expectedName: choice.name,
                expectedDensityGsm: choice.density} : null;
        },
        isSelectionEnterTarget(target) {
            return target === trigger && !picker.open && returnedFromSelection;
        }
    };
}
