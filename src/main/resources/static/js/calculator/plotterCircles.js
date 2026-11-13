"use strict";

function csrfHeaders() {
    const token = document.querySelector('meta[name="_csrf"]')?.content;
    const header = document.querySelector('meta[name="_csrf_header"]')?.content;
    return token && header ? {[header]: token} : {};
}

const btnCalculate = document.querySelector(".calculate");
const btnAdd = document.querySelector(".add");
const diameter = document.querySelector(".diameter");
const table = document.querySelector(".result .table");
const thead = table?.querySelector("thead");
const message = document.getElementById("plotterRequestStatus");
const requestActions = document.getElementById("plotterRequestActions");
const {request, showActions, takeDraft, preserveBeforeReload} = window.apeRequest;
const diameterKey = 'ape.plotter.diameter';
const editKey = btnAdd && 'ape.plotter.edit:' + btnAdd.dataset.actor;
let editDraft = editKey && takeDraft(editKey);
let busy = false;
diameter.value = takeDraft(diameterKey) ?? editDraft?.diameter ?? diameter.value;

const plotterColumns = [
    ["selfAdhesivePaper320x450ToSubstrate", "bg-info-subtle"],
    ["selfAdhesivePaper324x470ToSubstrate", "bg-info-subtle"],
    ["selfAdhesivePaper324x487ToSubstrate", "bg-info-subtle"],
    ["selfAdhesiveUPM320x450ToSubstrate", "bg-warning-subtle"],
    ["paper320x450", "bg-success-subtle"],
    ["paper324x470", "bg-success-subtle"],
    ["paper324x487", "bg-success-subtle"]
];
const plotterRows = ["before", "result", "after"];

if (btnCalculate && diameter && thead) {
    btnCalculate.addEventListener("click", () => showPlotterCircles(renderPlotterResults));
    btnAdd?.addEventListener("click", () => showPlotterCircles(renderPlotterEditor));
}

function requestPlotter(url, method, data) {
    return request(url, {
        method,
        body: JSON.stringify(data),
        headers: {"Content-Type": "application/json", ...csrfHeaders()}
    });
}

async function showPlotterCircles(render) {
    if (busy || !validatePlotterInput(diameter)) return;
    const requestedDiameter = diameter.value;
    busy = true;
    message.textContent = 'Загружаем данные…';
    showActions(requestActions);

    try {
        const {data} = await requestPlotter("/api/plotterCirclesDiameter", "POST", requestedDiameter);
        if (!data || !plotterRows.every(key => {
            const row = data[key];
            return row === null || (row && typeof row === "object" && !Array.isArray(row));
        })) {
            throw new Error("Invalid plotter response");
        }

        const body = render(data, requestedDiameter);
        table.querySelector("tbody")?.remove();
        thead.after(body);
        table.classList.remove("hidden");
        message.textContent = body.dataset.restored ? 'Черновик восстановлен. Сверьте значения с актуальными данными перед сохранением.' : '';
    } catch (error) {
        message.textContent = (error.kind ? error.message : 'Не удалось обработать данные плоттера.') +
            ' Повторите запрос вручную.';
        showActions(requestActions, error, () => editDraft
            ? preserveBeforeReload(editKey, editDraft, message)
            : preserveBeforeReload(diameterKey, diameter.value, message));
    } finally {
        busy = false;
    }
}

function renderPlotterResults(data) {
    const body = document.createElement("tbody");
    for (const key of plotterRows) {
        const item = data[key];
        const row = document.createElement("tr");
        const heading = document.createElement("th");
        heading.scope = "row";
        heading.textContent = plotterCellText(item?.diameter);
        if (key === "result") heading.className = "bg-primary-subtle";
        row.append(heading);

        for (const [field, highlight] of plotterColumns) {
            const cell = document.createElement("td");
            const value = item?.[field];
            cell.textContent = value === -1 || value === "-1" ? "--" : plotterCellText(value);
            if (key === "result") cell.className = highlight;
            row.append(cell);
        }
        body.append(row);
    }
    return body;
}

function plotterCellText(value) {
    if (typeof value === "string" && value.trim()) return value;
    return Number.isInteger(value) ? String(value) : "--";
}

function renderPlotterEditor(data, requestedDiameter) {
    const existing = data.result;
    if (existing && (!isPlotterInteger(existing.id) || !isPlotterInteger(existing.diameter)
            || !plotterColumns.every(([field]) => isPlotterInteger(existing[field])))) {
        throw new Error("Invalid plotter record");
    }

    const body = document.createElement("tbody");
    const row = document.createElement("tr");
    const heading = document.createElement("th");
    heading.scope = "row";
    heading.append(plotterInput("diameterEdit", existing?.diameter ?? requestedDiameter, true));
    row.append(heading);
    const inputs = [];
    const restored = editDraft?.diameter === requestedDiameter;
    for (const [field] of plotterColumns) {
        const cell = document.createElement("td");
        const input = plotterInput(field, existing?.[field] ?? -1);
        if (restored && typeof editDraft.values[field] === 'string') input.value = editDraft.values[field];
        inputs.push([field, input]);
        cell.append(input);
        row.append(cell);
    }

    const actions = document.createElement("tr");
    const actionCell = document.createElement("td");
    actionCell.colSpan = plotterColumns.length + 1;
    const save = document.createElement("button");
    save.type = "button";
    save.className = "btn btn-primary saveDiameter";
    save.textContent = "Сохранить";
    actionCell.append(save);
    actions.append(actionCell);
    body.append(row, actions);
    if (restored) {
        body.dataset.restored = 'true';
        editDraft = null;
    }

    let uncertain = false;
    save.addEventListener("click", async () => {
        if (busy || uncertain) return;
        const update = {diameter: String(existing?.diameter ?? requestedDiameter)};
        if (existing) update.id = existing.id;
        for (const [field, input] of inputs) {
            if (!validatePlotterInput(input, true)) return;
            update[field] = input.value === "" ? -1 : input.value;
        }

        busy = save.disabled = true;
        message.textContent = 'Сохраняем данные…';
        showActions(requestActions);
        try {
            await requestPlotter("/api/plotterCircles", "PUT", update);
            if (editDraft?.diameter === requestedDiameter) editDraft = null;
            if (table.querySelector("tbody") === body) {
                body.remove();
                table.classList.add("hidden");
            }
            message.textContent = 'Изменения сохранены.';
        } catch (error) {
            uncertain = !['unauthorized', 'forbidden'].includes(error.kind);
            const captureDraft = () => ({diameter: requestedDiameter,
                values: Object.fromEntries(inputs.map(([key, input]) => [key, input.value]))});
            editDraft = captureDraft();
            message.textContent = error.message + (uncertain ?
                ' Результат сохранения неизвестен. Проверьте данные перед новой попыткой.' : '');
            showActions(requestActions, error, () => preserveBeforeReload(editKey, captureDraft(), message));
        } finally {
            busy = false;
            save.disabled = uncertain;
        }
    });
    return body;
}

function plotterInput(field, value, disabled = false) {
    const input = document.createElement("input");
    input.type = "number";
    input.className = "form-control " + field;
    input.value = value === -1 && !disabled ? "" : String(value);
    input.disabled = disabled;
    return input;
}

function isPlotterInteger(value) {
    return Number.isInteger(value) && value >= -2147483648 && value <= 2147483647;
}

function validatePlotterInput(input, allowEmpty = false) {
    const valid = (allowEmpty && input.value === "" && !input.validity.badInput)
        || (/^-?\d+$/.test(input.value) && isPlotterInteger(Number(input.value)));
    if (!valid) {
        input.setCustomValidity("Введите целое число.");
        input.reportValidity();
        input.setCustomValidity("");
    }
    return valid;
}
