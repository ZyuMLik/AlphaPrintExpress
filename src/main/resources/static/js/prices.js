"use strict";

let laminations = document.querySelectorAll(".laminations");
const tableHeaderLaminations = document.querySelector(".table-header-laminations");
let laminationsAgency = document.querySelectorAll(".laminations-agency")
const tableHeaderLaminationsAgency = document.querySelector(".table-header-laminations-agency")
// console.log(laminations)
// console.log(tableHeaderLaminations)

laminationsSort(laminations, tableHeaderLaminations);
laminationsSort(laminationsAgency, tableHeaderLaminationsAgency);


function laminationsSort (laminations, tableHeaderLaminations) {
    laminations = Array.from(laminations).reverse();
    laminations.forEach(lamRow =>{
        tableHeaderLaminations.insertAdjacentElement("afterend", lamRow)


        if (lamRow.innerText.includes("Глянцевая рулонная\t32")) {
            tableHeaderLaminations.insertAdjacentHTML("afterend", `<tr><th colspan="9"> ГЛЯНЦЕВАЯ ЛАМИНАЦИЯ</th></tr><tr><th> Рулонная</th><th colspan="9"></th></tr>`)
        }
        if (lamRow.innerText.includes("Матовая рулонная\t32")) {
            tableHeaderLaminations.insertAdjacentHTML("afterend", `<tr><th colspan="9"> МАТОВАЯ ЛАМИНАЦИЯ</th></tr><tr><th> Рулонная</th><th colspan="9"></th></tr>`)
        }
        if (lamRow.innerText.includes("Рулонная Silk Feel\t28")) {
            tableHeaderLaminations.insertAdjacentHTML("afterend", `<tr><th colspan="9">СПЕЦИАЛИЗИРОВАННАЯ ЛАМИНАЦИЯ</th></tr>`)
        }
        if (lamRow.innerText.includes("Глянцевая пакетная\t75")) {
            tableHeaderLaminations.insertAdjacentHTML("afterend", `<tr><th>Пакетная</th><th colspan="9"></th></tr>`)
        }
        if (lamRow.innerText.includes("Матовая пакетная\t75")) {
            tableHeaderLaminations.insertAdjacentHTML("afterend", `<tr><th>Пакетная</th><th colspan="9"></th></tr>`)
        }

        // if (lamRow.innerText === "Глянцевая рулонная\t32\t40\t26\t24\t21\t19\t16\t14") console.log("lamRow.innerText")

    })
}