"use strict";

function csrfHeaders() {
    const token = document.querySelector('meta[name="_csrf"]')?.content;
    const header = document.querySelector('meta[name="_csrf_header"]')?.content;
    return token && header ? {[header]: token} : {};
}

const result = document.querySelector(".result");
const btnCalculate = document.querySelector(".calculate");
const btnAdd = document.querySelector(".add");
const diameter = document.querySelector(".diameter");
const thead = document.querySelector("thead");
const table = document.querySelector(".table");


btnCalculate.addEventListener('click', function (e) {
    // e.preventDefault();

    table.classList.remove("hidden");

    fetch("/api/plotterCirclesDiameter", {
        method: "POST",
        body: JSON.stringify(diameter.value),
        headers: {"Content-Type": "application/json", ...csrfHeaders()}
    })
    .then(res => {
        if (!res.ok) throw new Error(`Plotter request failed: ${res.status}`);
        return res.json();
    })
    .then(plotterCirclesBeforeResultAfter => {
        if (plotterCirclesBeforeResultAfter.before == null) {
            plotterCirclesBeforeResultAfter.before = {};
            plotterCirclesBeforeResultAfter.before.diameter = "--";
            plotterCirclesBeforeResultAfter.before.selfAdhesivePaper320x450ToSubstrate = "--";
            plotterCirclesBeforeResultAfter.before.selfAdhesivePaper324x470ToSubstrate = "--";
            plotterCirclesBeforeResultAfter.before.selfAdhesivePaper324x487ToSubstrate = "--";
            plotterCirclesBeforeResultAfter.before.selfAdhesiveUPM320x450ToSubstrate = "--";
            plotterCirclesBeforeResultAfter.before.paper320x450 = "--";
            plotterCirclesBeforeResultAfter.before.paper324x470 = "--";
            plotterCirclesBeforeResultAfter.before.paper324x487 = "--";

        }
        if (plotterCirclesBeforeResultAfter.result == null) {
            plotterCirclesBeforeResultAfter.result = {};
            plotterCirclesBeforeResultAfter.result.diameter = "--";
            plotterCirclesBeforeResultAfter.result.selfAdhesivePaper320x450ToSubstrate = "--";
            plotterCirclesBeforeResultAfter.result.selfAdhesivePaper324x470ToSubstrate = "--";
            plotterCirclesBeforeResultAfter.result.selfAdhesivePaper324x487ToSubstrate = "--";
            plotterCirclesBeforeResultAfter.result.selfAdhesiveUPM320x450ToSubstrate = "--";
            plotterCirclesBeforeResultAfter.result.paper320x450 = "--";
            plotterCirclesBeforeResultAfter.result.paper324x470 = "--";
            plotterCirclesBeforeResultAfter.result.paper324x487 = "--";

        }
        if (plotterCirclesBeforeResultAfter.after == null) {
            plotterCirclesBeforeResultAfter.after = {};
            plotterCirclesBeforeResultAfter.after.diameter = "--";
            plotterCirclesBeforeResultAfter.after.selfAdhesivePaper320x450ToSubstrate = "--";
            plotterCirclesBeforeResultAfter.after.selfAdhesivePaper324x470ToSubstrate = "--";
            plotterCirclesBeforeResultAfter.after.selfAdhesivePaper324x487ToSubstrate = "--";
            plotterCirclesBeforeResultAfter.after.selfAdhesiveUPM320x450ToSubstrate = "--";
            plotterCirclesBeforeResultAfter.after.paper320x450 = "--";
            plotterCirclesBeforeResultAfter.after.paper324x470 = "--";
            plotterCirclesBeforeResultAfter.after.paper324x487 = "--";

        }
        const resultHTML = `
            <tbody>
                <tr>
                    <th scope="row">${plotterCirclesBeforeResultAfter.before.diameter}</th>
                    <td>${plotterCirclesBeforeResultAfter.before.selfAdhesivePaper320x450ToSubstrate != -1 ? plotterCirclesBeforeResultAfter.before.selfAdhesivePaper320x450ToSubstrate : "--"}</td>
                    <td>${plotterCirclesBeforeResultAfter.before.selfAdhesivePaper324x470ToSubstrate != -1 ? plotterCirclesBeforeResultAfter.before.selfAdhesivePaper324x470ToSubstrate : "--"}</td>
                    <td>${plotterCirclesBeforeResultAfter.before.selfAdhesivePaper324x487ToSubstrate != -1 ? plotterCirclesBeforeResultAfter.before.selfAdhesivePaper324x487ToSubstrate : "--"}</td>
                    <td>${plotterCirclesBeforeResultAfter.before.selfAdhesiveUPM320x450ToSubstrate != -1 ? plotterCirclesBeforeResultAfter.before.selfAdhesiveUPM320x450ToSubstrate : "--"}</td>
                    <td>${plotterCirclesBeforeResultAfter.before.paper320x450 != -1 ? plotterCirclesBeforeResultAfter.before.paper320x450 : "--"}</td>
                    <td>${plotterCirclesBeforeResultAfter.before.paper324x470 != -1 ? plotterCirclesBeforeResultAfter.before.paper324x470 : "--"}</td>
                    <td>${plotterCirclesBeforeResultAfter.before.paper324x487 != -1 ? plotterCirclesBeforeResultAfter.before.paper324x487 : "--"}</td>
                </tr>
                <tr>
                    <th scope="row" class="bg-primary-subtle">${plotterCirclesBeforeResultAfter.result.diameter}</th>
                    <td class="bg-info-subtle">${plotterCirclesBeforeResultAfter.result.selfAdhesivePaper320x450ToSubstrate != -1 ? plotterCirclesBeforeResultAfter.result.selfAdhesivePaper320x450ToSubstrate : "--"}</td>
                    <td class="bg-info-subtle">${plotterCirclesBeforeResultAfter.result.selfAdhesivePaper324x470ToSubstrate != -1 ? plotterCirclesBeforeResultAfter.result.selfAdhesivePaper324x470ToSubstrate : "--"}</td>
                    <td class="bg-info-subtle">${plotterCirclesBeforeResultAfter.result.selfAdhesivePaper324x487ToSubstrate != -1 ? plotterCirclesBeforeResultAfter.result.selfAdhesivePaper324x487ToSubstrate : "--"}</td>
                    <td class="bg-warning-subtle">${plotterCirclesBeforeResultAfter.result.selfAdhesiveUPM320x450ToSubstrate != -1 ? plotterCirclesBeforeResultAfter.result.selfAdhesiveUPM320x450ToSubstrate : "--"}</td>
                    <td class="bg-success-subtle">${plotterCirclesBeforeResultAfter.result.paper320x450 != -1 ? plotterCirclesBeforeResultAfter.result.paper320x450 : "--"}</td>
                    <td class="bg-success-subtle">${plotterCirclesBeforeResultAfter.result.paper324x470 != -1 ? plotterCirclesBeforeResultAfter.result.paper324x470 : "--"}</td>
                    <td class="bg-success-subtle">${plotterCirclesBeforeResultAfter.result.paper324x487 != -1 ? plotterCirclesBeforeResultAfter.result.paper324x487 : "--"}</td>
                </tr>
                <tr>
                    <th scope="row">${plotterCirclesBeforeResultAfter.after.diameter}</th>
                    <td>${plotterCirclesBeforeResultAfter.after.selfAdhesivePaper320x450ToSubstrate != -1 ? plotterCirclesBeforeResultAfter.after.selfAdhesivePaper320x450ToSubstrate : "--"}</td>
                    <td>${plotterCirclesBeforeResultAfter.after.selfAdhesivePaper324x470ToSubstrate != -1 ? plotterCirclesBeforeResultAfter.after.selfAdhesivePaper324x470ToSubstrate : "--"}</td>
                    <td>${plotterCirclesBeforeResultAfter.after.selfAdhesivePaper324x487ToSubstrate != -1 ? plotterCirclesBeforeResultAfter.after.selfAdhesivePaper324x487ToSubstrate : "--"}</td>
                    <td>${plotterCirclesBeforeResultAfter.after.selfAdhesiveUPM320x450ToSubstrate != -1 ? plotterCirclesBeforeResultAfter.after.selfAdhesiveUPM320x450ToSubstrate : "--"}</td>
                    <td>${plotterCirclesBeforeResultAfter.after.paper320x450 != -1 ? plotterCirclesBeforeResultAfter.after.paper320x450 : "--"}</td>
                    <td>${plotterCirclesBeforeResultAfter.after.paper324x470 != -1 ? plotterCirclesBeforeResultAfter.after.paper324x470 : "--"}</td>
                    <td>${plotterCirclesBeforeResultAfter.after.paper324x487 != -1 ? plotterCirclesBeforeResultAfter.after.paper324x487 : "--"}</td>
                </tr>
            <tbody>
        `;
        removeTbody();
        thead.insertAdjacentHTML("afterend", resultHTML);
    })
    .catch(error => console.error(error));
})

btnAdd.addEventListener('click', function (e) {
    if (table.classList.contains("hidden")) table.classList.remove("hidden");
    const plotterCircles = {};

    fetch("/api/plotterCirclesDiameter", {
        method: "POST",
        body: JSON.stringify(diameter.value),
        headers: {"Content-Type": "application/json", ...csrfHeaders()}
    })
        .then(res => {
            if (!res.ok) throw new Error(`Plotter request failed: ${res.status}`);
            return res.json();
        })
        .then(plotterCirclesBeforeResultAfter => {
            if (plotterCirclesBeforeResultAfter.result !== null) {
                for (let key in plotterCirclesBeforeResultAfter.result) {
                    plotterCircles[key] = plotterCirclesBeforeResultAfter.result[key];
                    if (plotterCircles[key] === -1) plotterCircles[key] = "";
                }
            } else {
                plotterCircles.diameter = diameter.value
                plotterCircles.selfAdhesivePaper320x450ToSubstrate = ""
                plotterCircles.selfAdhesivePaper324x470ToSubstrate = ""
                plotterCircles.selfAdhesivePaper324x487ToSubstrate = ""
                plotterCircles.selfAdhesiveUPM320x450ToSubstrate = ""
                plotterCircles.paper320x450 = ""
                plotterCircles.paper324x470 = ""
                plotterCircles.paper324x487 = ""
            }

            const addHTML = `
        <tbody>
            
                <th scope="row"><input type="number" value="${plotterCircles.diameter}" class="form-control diameterEdit" disabled/></th>
                <td><input type="number" value="${plotterCircles.selfAdhesivePaper320x450ToSubstrate}" class="form-control selfAdhesivePaper320x450ToSubstrate"/></td>
                <td><input type="number" value="${plotterCircles.selfAdhesivePaper324x470ToSubstrate}" class="form-control selfAdhesivePaper324x470ToSubstrate"/></td>
                <td><input type="number" value="${plotterCircles.selfAdhesivePaper324x487ToSubstrate}" class="form-control selfAdhesivePaper324x487ToSubstrate"/></td>
                <td><input type="number" value="${plotterCircles.selfAdhesiveUPM320x450ToSubstrate}" class="form-control selfAdhesiveUPM320x450ToSubstrate"/></td>
                <td><input type="number" value="${plotterCircles.paper320x450}" class="form-control paper320x450"/></td>
                <td><input type="number" value="${plotterCircles.paper324x470}" class="form-control paper324x470"/></td>
                <td><input type="number" value="${plotterCircles.paper324x487}" class="form-control paper324x487"/></td>
            </tr>
            <button type="submit" class="btn btn-primary saveDiameter">Сохранить</button>
        </tbody>
    `;
            removeTbody();
            thead.insertAdjacentHTML("afterend", addHTML);

            const saveDiameter = document.querySelector(".saveDiameter")

            saveDiameter.addEventListener("click", function () {

                plotterCircles.diameter = document.querySelector(".diameterEdit").value;
                plotterCircles.selfAdhesivePaper320x450ToSubstrate = document.querySelector(".selfAdhesivePaper320x450ToSubstrate").value;
                plotterCircles.selfAdhesivePaper324x470ToSubstrate = document.querySelector(".selfAdhesivePaper324x470ToSubstrate").value;
                plotterCircles.selfAdhesivePaper324x487ToSubstrate = document.querySelector(".selfAdhesivePaper324x487ToSubstrate").value;
                plotterCircles.selfAdhesiveUPM320x450ToSubstrate = document.querySelector(".selfAdhesiveUPM320x450ToSubstrate").value;
                plotterCircles.paper320x450 = document.querySelector(".paper320x450").value;
                plotterCircles.paper324x470 = document.querySelector(".paper324x470").value;
                plotterCircles.paper324x487 = document.querySelector(".paper324x487").value;

                for (let key in plotterCircles) {
                    if (plotterCircles[key] === "") plotterCircles[key] = -1;
                }

                fetch("/api/plotterCircles", {
                    method: "PUT",
                    body: JSON.stringify(plotterCircles),
                    headers: {"Content-Type": "application/json", ...csrfHeaders()}
                })
                    .then(res =>{
                        if (!res.ok) throw new Error(`Plotter update failed: ${res.status}`);
                        if (res.ok) {
                            removeTbody()
                            table.classList.add("hidden")
                        }
                    })
                    .catch(error => console.error(error));
            })
        })
        .catch(error => console.error(error));




})

function removeTbody() {
    const saveDiameter = document.querySelector(".saveDiameter");
    const tbody = document.querySelector("tbody");
    if (tbody !== null) tbody.remove();
    if (saveDiameter !== null) saveDiameter.remove();
}
