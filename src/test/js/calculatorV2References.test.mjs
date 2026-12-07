import test from 'node:test';
import assert from 'node:assert/strict';
import {capabilitiesStatus, createReference, paperStatus} from '../../main/resources/static/js/calculator/v2/references.mjs';
import {choosePaperDensity, choosePaperMaterial, paperNeedsReview, reconcilePaperSelection, searchPaper}
    from '../../main/resources/static/js/calculator/v2/paper-picker.mjs';
import {filmWidths, resolveRollSelection, rollChoices, visibleChroma}
    from '../../main/resources/static/js/calculator/v2/capabilities.mjs';

const position = (id, historicalFormatLabel) => ({positionKey: 'paper_prices:' + id, historicalFormatLabel});
const density = (densityGsm, ...positions) => ({
    densityGsm, positions, ambiguous: positions.length > 1, requiresPriceListReview: false
});
const coated = {name: 'Мёлованная—Бумага <яркая>', densities: [density(130, position(17)), density(300, position(21))]};
const anotherCoated = {name: 'Мелованная Классик', densities: [density(300, position(88))]};
const office = {name: 'Офсетная', densities: [density(130, position(42))]};
const formatGroup = density(300, position(11, 'SRA3'), position(13, 'A4'));
const ford = {name: 'Формат', densities: [formatGroup]};
const ordinary = {surface: 'MATTE', thicknessMicrons: 125, physicalWidthsMm: ['305'],
    standardBasisWidthMm: '330', standardProductionWidthMm: '305', standardProductionWidthAvailable: true};
const special = {materialKey: 'film-test', name: 'Фактура <образец>', thicknessMicrons: 42, physicalWidthMm: '330',
    tariffMappingStatus: 'NOT_CONFIGURED'};
const capabilities = {modes: [{mode: 'STANDARD'}], priceLists: ['STANDARD'], chromaOptions: [],
    finishingOperations: [], defaults: {sheetMm: {}, longSheetMm: {}, productOrientations: []}, longSheet: {},
    lamination: {catalogStatus: 'AVAILABLE', ordinary: [ordinary], special: [special]}};

test('both references can load independently and paper can be empty', async () => {
    const paper = [];
    const tech = [];
    await Promise.all([
        createReference(async () => ({materials: []}), paperStatus, state => paper.push(state.status)).reload(),
        createReference(async () => capabilities, capabilitiesStatus, state => tech.push(state.status)).reload()
    ]);
    assert.deepEqual(paper, ['loading', 'empty']);
    assert.deepEqual(tech, ['loading', 'ready']);
});

for (const failing of ['paper', 'capabilities']) {
    test('independent source recovery: ' + failing, async () => {
        let first = true;
        const traces = {paper: [], capabilities: []};
        const build = (name, data, classify) => createReference(async () => {
            if (name === failing && first) {
                first = false;
                throw Error('unavailable');
            }
            return data;
        }, classify, state => traces[name].push(state.status));
        const paper = build('paper', {materials: [coated]}, paperStatus);
        const tech = build('capabilities', capabilities, capabilitiesStatus);
        await Promise.all([paper.reload(), tech.reload()]);
        await (failing === 'paper' ? paper : tech).reload();
        assert.deepEqual(traces[failing], ['loading', 'error', 'loading', 'ready']);
        assert.deepEqual(traces[failing === 'paper' ? 'capabilities' : 'paper'], ['loading', 'ready']);
    });
}

test('overlapping reloads discard a stale result even when transport ignores abort', async () => {
    const requests = [];
    const states = [];
    const reference = createReference(signal => new Promise(resolve => requests.push({signal, resolve})),
        paperStatus, state => states.push(state));
    const first = reference.reload();
    const second = reference.reload();
    assert.equal(requests[0].signal.aborted, true);
    requests[1].resolve({materials: [coated]});
    await second;
    requests[0].resolve({materials: [office]});
    await first;
    assert.equal(states.at(-1).data.materials[0], coated);
    const refresh = reference.reload();
    assert.equal(states.at(-1).status, 'refreshing');
    requests[2].resolve({materials: []});
    await refresh;
    assert.equal(states.at(-1).status, 'empty');
});

test('unexpected catalog shape produces a retryable error', async () => {
    const states = [];
    await createReference(async () => ({materials: null}), paperStatus, s => states.push(s.status)).reload();
    assert.deepEqual(states, ['loading', 'error']);
});

test('search normalizes separators and ё, requires all tokens and matches an exact density', () => {
    const materials = [coated, anotherCoated, office];
    assert.deepEqual(searchPaper(materials, '  МЕЛ—бумага 300 '), [{material: coated, matchedDensity: 300}]);
    assert.deepEqual(searchPaper(materials, 'мел 30'), []);
    assert.deepEqual(searchPaper(materials, 'мел 130 300'), []);
    assert.deepEqual(searchPaper(materials, 'бумага офисная'), []);
    assert.deepEqual(searchPaper(materials, 'мел').map(row => row.material), [coated, anotherCoated]);
});

test('selects one available density, preserves matching density without transferring old ID', () => {
    assert.deepEqual(choosePaperMaterial(coated, null, null), {name: coated.name, density: null, key: null});
    assert.deepEqual(choosePaperMaterial(coated, 300, 130), {name: coated.name, density: 300, key: 'paper_prices:21'});
    assert.deepEqual(choosePaperMaterial(anotherCoated, null, 300),
        {name: anotherCoated.name, density: 300, key: 'paper_prices:88'});
    assert.deepEqual(choosePaperMaterial(office, null, 300), {name: office.name, density: 130, key: 'paper_prices:42'});
    assert.equal(choosePaperDensity(coated, 250).key, null);
});

test('ambiguity requires an explicit distinguishable position and honors the review flag', () => {
    assert.deepEqual(choosePaperMaterial(ford, null, null), {name: 'Формат', density: 300, key: null});
    assert.equal(choosePaperDensity(ford, 300, 'paper_prices:13').key, 'paper_prices:13');
    assert.equal(choosePaperDensity(ford, 300, 'paper_prices:14').key, null);
    const review = {...ford, densities: [{...formatGroup, requiresPriceListReview: true}]};
    assert.equal(choosePaperDensity(review, 300, 'paper_prices:13').key, null);
});

test('equivalent Unicode whitespace blocks every tariff key without changing original values', () => {
    for (const visuallySame of ['Лист  А', 'Лист\u00A0А', 'Лист\u202FА', 'Лист\u2007А', 'Лист\u2009А',
        ' \tЛист\r\n\tА ', '\u202FЛист \u00A0\t\u2009А\u2007']) {
        const group = density(300, position(27, 'Лист А'), position(28, visuallySame));
        const material = {name: 'Исходное  имя', densities: [group]};
        assert.equal(paperNeedsReview(group), true);
        for (const key of ['paper_prices:27', 'paper_prices:28']) {
            assert.deepEqual(choosePaperDensity(material, 300, key),
                {name: material.name, density: 300, key: null});
        }
        assert.deepEqual(group.positions, [position(27, 'Лист А'), position(28, visuallySame)]);

        const prior = {...material, densities: [density(300, position(27, 'Лист А'), position(28, 'Лист Б'))]};
        const oldChoice = choosePaperDensity(prior, 300, 'paper_prices:27');
        assert.equal(oldChoice.key, 'paper_prices:27');
        assert.deepEqual(reconcilePaperSelection([prior], [material], oldChoice),
            {choice: {...oldChoice, key: null}, changed: true});
    }
});

test('distinct labels stay selectable with their exact identity unless the server requires review', () => {
    const original = 'Лист\u00A0Б';
    const group = density(300, position(27, 'Лист А'), position(28, original));
    const material = {name: 'Исходное\u00A0имя', densities: [group]};
    const choice = choosePaperDensity(material, 300, 'paper_prices:28');
    assert.deepEqual(choice, {name: material.name, density: 300, key: 'paper_prices:28'});
    assert.equal(group.positions[1].historicalFormatLabel, original);
    assert.deepEqual(reconcilePaperSelection([material], [material], choice), {choice, changed: false});
    const review = {...material, densities: [{...group, requiresPriceListReview: true}]};
    assert.equal(choosePaperDensity(review, 300, 'paper_prices:28').key, null);
    assert.deepEqual(reconcilePaperSelection([material], [review], choice),
        {choice: {...choice, key: null}, changed: true});
});

test('refresh invalidates a disappeared, renamed, moved or newly ambiguous position', () => {
    const choice = choosePaperMaterial(coated, 300, null);
    for (const updated of [
        [],
        [{...coated, name: 'Другое название'}],
        [{...coated, densities: [density(130, position(21))]}],
        [{...coated, densities: [density(300, position(91))]}],
        [{...coated, densities: [density(300, position(21), position(22))]}]
    ]) {
        const updatedChoice = reconcilePaperSelection([coated], updated, choice);
        assert.equal(updatedChoice.choice.key, null);
        assert.equal(updatedChoice.changed, true);
    }
    assert.deepEqual(reconcilePaperSelection([coated], [coated], choice), {choice, changed: false});
});

test('ordinary and special materials are independent and only returned thicknesses appear', () => {
    for (const catalogStatus of ['AVAILABLE', 'CONFLICTING']) {
        const materials = rollChoices({...capabilities.lamination, catalogStatus});
        assert.deepEqual(materials.map(group => [group.special, group.rows.map(row => row.thicknessMicrons)]),
            [[false, [125]], [true, [42]]]);
        assert.deepEqual(filmWidths(materials[0], ordinary),
            {physical: ['305'], production: '305', commercial: '330', standardAvailable: true});
        assert.deepEqual(filmWidths(materials[1], special),
            {physical: ['330'], tariffMappingMissing: true, standardAvailable: true});
    }
    assert.equal(filmWidths({special: false}, {...ordinary, standardProductionWidthAvailable: false}).standardAvailable, false);
});

test('UNKNOWN and EMPTY never expose local fallback rolls', () => {
    for (const catalogStatus of ['UNKNOWN', 'EMPTY']) {
        assert.deepEqual(rollChoices({...capabilities.lamination, catalogStatus}), []);
    }
});

test('selected roll remains pending across unknown, empty and failed reads, and restores exactly', () => {
    const intent = {materialKey: 'ordinary:MATTE', label: 'Матовая', thicknessMicrons: 125};
    assert.equal(resolveRollSelection(rollChoices(capabilities.lamination), intent).status, 'CONFIRMED');
    for (const choices of [[], ...['UNKNOWN', 'EMPTY'].map(catalogStatus =>
        rollChoices({...capabilities.lamination, catalogStatus}))]) {
        const result = resolveRollSelection(choices, intent);
        assert.equal(result.kind, 'ROLL');
        assert.equal(result.status, 'UNCONFIRMED');
        assert.equal(result.intent, intent);
        assert.equal(result.row, undefined);
        assert.equal(resolveRollSelection(rollChoices(capabilities.lamination), intent).row, ordinary);
    }
});

test('conflicts and replacement gauges never confirm an alternative film', () => {
    const intent = {materialKey: 'ordinary:MATTE', thicknessMicrons: 125};
    const conflicts = {...capabilities.lamination, catalogStatus: 'CONFLICTING'};
    assert.equal(resolveRollSelection(rollChoices(conflicts), intent).status, 'CONFIRMED');
    assert.equal(resolveRollSelection(rollChoices({...conflicts, ordinary: []}), intent).status, 'UNCONFIRMED');
    assert.equal(resolveRollSelection(rollChoices({...conflicts, ordinary: [{...ordinary, thicknessMicrons: 75}]}),
        intent).status, 'UNCONFIRMED');
    assert.equal(resolveRollSelection(rollChoices({...conflicts, ordinary: [{...ordinary,
        standardProductionWidthAvailable: false}]}), intent).status, 'UNCONFIRMED');
    const specialIntent = {materialKey: 'special:film-test', thicknessMicrons: 42, physicalWidthMm: '330'};
    for (const replacements of [[], [{...special, physicalWidthMm: '305'}]]) {
        assert.equal(resolveRollSelection(rollChoices({...conflicts, special: replacements}), specialIntent)
            .status, 'UNCONFIRMED');
    }
    assert.equal(resolveRollSelection(rollChoices(conflicts), specialIntent).row, special);
    assert.deepEqual(resolveRollSelection(rollChoices(conflicts), null), {kind: 'NONE', status: 'CONFIRMED'});
});

test('the form orders only declared chroma options and adds no fallback', () => {
    assert.deepEqual(visibleChroma([{code: '0+0'}, {code: '4+4'}, {code: '1+1'}]).map(option => option.code),
        ['4+4', '1+1', '0+0']);
});
