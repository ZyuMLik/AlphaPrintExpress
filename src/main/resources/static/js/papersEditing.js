"use strict"

function csrfHeaders() {
    const token = document.querySelector('meta[name="_csrf"]')?.content;
    const header = document.querySelector('meta[name="_csrf_header"]')?.content;
    return token && header ? {[header]: token} : {};
}

// Работа с бумагой по клику по позиции

const table = document.querySelector(".table");
const modalWindow = document.querySelector(".modal-window");
const overlay = document.querySelector(".overlay");
const btnClose = document.querySelector(".btn--close-modal");

const paperCell = document.getElementById("paperCell");
const officePaper = document.getElementById("officePaper")
const paperName = document.getElementById("paperName");
const paperDensity = document.getElementById("paperDensity");
const paperWidth = document.getElementById("paperWidth");
const paperHeight = document.getElementById("paperHeight");
const paperSheets = document.getElementById("paperSheets");
const addSheets = document.getElementById("addSheets");
const btnPaperSave = document.getElementById("btnPaperSave")

const validFormModal = document.getElementById("validFormModal")

let paperForEditing;
table.addEventListener("click", (e) => {
    // e.preventDefault();
    // console.log(e.target)
    if (e.target.parentElement.classList.contains("table-row")
        // || e.target.classList.contains("btn-secondary")
    ) {
        // console.log(e.target.parentElement)
        const paperId = e.target.parentElement.getAttribute("id");
        fetch(`/api/papers/${paperId}`)
            .then(res => res.json())
            .then(paper => {
                // console.log(paper)
                paperForEditing = paper;
                paperCell.value = paper.cell;
                officePaper.value = paper.officePaper.id;
                paperName.value = paper.name;
                paperDensity.value = paper.density;
                paperWidth.value = paper.width;
                paperHeight.value = paper.height;
                paperSheets.value = paper.sheets;
                addSheets.value = 0;
            })
        openModalWidow();
    }
})

btnPaperSave.addEventListener("click", (e) => {
    e.preventDefault();

    if (paperCell.value.length < 3 ) {
        validFormModal.innerText = "Номер ячейки должен быть не меньше 3 символов"
        validFormModal.classList.remove("hidden")
        return;
    }
    if (paperName.value.trim().length < 3) {
        validFormModal.innerText = "Наименование должено быть не меньше 3 символов"
        validFormModal.classList.remove("hidden")
        return;
    }

    if (paperDensity.value < 40) {
        validFormModal.innerText = "Плотность бумаги не может быть меньше 40 г/м2"
        validFormModal.classList.remove("hidden")
        return;
    }

    if (paperWidth.value < 140 || paperHeight.value < 140) {
        validFormModal.innerText = "Слишком маленький размер листа"
        validFormModal.classList.remove("hidden")
        return;
    }

    paperForEditing.cell = paperCell.value;
    paperForEditing.name = paperName.value;
    paperForEditing.density = paperDensity.value;
    paperForEditing.width = paperWidth.value;
    paperForEditing.height = paperHeight.value;
    paperForEditing.sheets = addSheets.value;
    paperForEditing.officePaper.id = officePaper.value;
    if (officePaper.value === "1") paperForEditing.officePaper.office = "Крылова";
    if (officePaper.value === "2") paperForEditing.officePaper.office = "Маркса";

    fetch("api/papers"
        , {
            method: "PUT",
            body: JSON.stringify(paperForEditing),
            headers: {"Content-Type": "application/json", ...csrfHeaders()}
        })
        .then(res => {
            if (!res.ok) throw new Error(`Paper update failed: ${res.status}`);
            if (res.ok) {
                // const paperRow = document.getElementById(paperForEditing.id)
                // paperRow.remove();
                // fetch(`/api/papers/${paperForEditing.id}`)
                //     .then(res => res.json())
                //     .then(paper => {
                //         const paperRowHtml = `
                //             <tr class="table-row"  id="${paper.id}">
                //
                //                 <td>${paper.cell}</td>
                //                 <td align="left">${paper.name}</td>
                //                 <td>${paper.name.toLowerCase().includes('пластик') ? paper.density + ' мкн' : paper.density + ' г/м2'}</td>
                //                 <td>${paper.width} х ${paper.height} мм</td>
                //                 <td class="${paper.sheets < 20 && paper.sheets >= 0 ? "text-bg-info" : ""}">${paper.sheets < 0 ? "--" : paper.sheets}</td>
                //                 ${paperRow.children[6].innerText !== "\n                        \n\n                " ? `
                //                 <form action="updatePaper">
                //                     <td>
                //                             <button type="submit" name="paperID" value="${paper.id}" class="btn btn-secondary btn-sm">Изменить</button>
                //
                //                     </td>
                //                 </form>
                //                 ` : ''}
                //
                //             </tr>
                // `;
                //         tableHeader.insertAdjacentHTML("afterend", paperRowHtml);
                //     })
                // tableHeader.insertAdjacentElement("afterend", paperRow);
                closeModalWidow();
                location.reload();


            }
        })
        .catch(error => console.error(error));
})

document.addEventListener("keydown", e => {
    if (e.key === "Escape" && !modalWindow.classList.contains("hidden")) {
        closeModalWidow();
    }
})
overlay.addEventListener("click", closeModalWidow);
btnClose.addEventListener("click", closeModalWidow)


function openModalWidow() {
    modalWindow.classList.remove("hidden")
    overlay.classList.remove("hidden")

}

function closeModalWidow() {
    modalWindow.classList.add("hidden")
    overlay.classList.add("hidden")
    validFormModal.classList.add("hidden")
}
