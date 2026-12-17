"use strict";

const specializedFilms = new Set([
    "Рулонная Silk Feel", "Рулонная Silk Feel Ultra Bond", "Рулонная голографическая"
]);

function addLaminationHeadings(rows, columns) {
    let previousGroup;
    let previousSubgroup;
    for (const row of rows) {
        const name = row.cells[0].textContent.trim();
        const ordinary = /^(Глянцевая|Матовая) (рулонная|пакетная)$/.exec(name);
        const group = ordinary ? ordinary[1].toUpperCase() + " ЛАМИНАЦИЯ" :
            specializedFilms.has(name) ? "СПЕЦИАЛИЗИРОВАННАЯ ЛАМИНАЦИЯ" : null;
        const subgroup = ordinary && (ordinary[2] === "рулонная" ? "Рулонная" : "Пакетная");

        if (group && group !== previousGroup) {
            row.insertAdjacentHTML("beforebegin", `<tr><th colspan="${columns}">${group}</th></tr>`);
        }
        if (subgroup && (group !== previousGroup || subgroup !== previousSubgroup)) {
            row.insertAdjacentHTML("beforebegin",
                `<tr><th>${subgroup}</th><th colspan="${columns - 1}"></th></tr>`);
        }
        previousGroup = group;
        previousSubgroup = subgroup;
    }
}

for (const suffix of ["", "-agency"]) {
    const header = document.querySelector(".table-header-laminations" + suffix);
    if (header) {
        addLaminationHeadings(document.querySelectorAll(".laminations" + suffix), header.cells.length);
    }
}
