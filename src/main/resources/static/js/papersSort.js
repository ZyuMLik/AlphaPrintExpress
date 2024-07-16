"use strict"
// сортировка столбцов

const tableRow = document.querySelectorAll(".table-row");
const tableHeader = document.querySelector(".table-header");
const tableHeaderCell = document.querySelector(".table-header-cell")
const tableHeaderName = document.querySelector(".table-header-name")
const tableHeaderDensity = document.querySelector(".table-header-density")
const tableHeaderSheetFormat = document.querySelector(".table-header-sheet-format")
const tableHeaderSheets = document.querySelector(".table-header-sheets")


function sortPaper(papers = [], column = 0) {
    papers = Array.from(papers)
    if (column === 2 || column === 4) {
        papers.sort((a, b) => {
            if (b.children[column].textContent.split(" ")[0] === "--"){
                return -1;
            }

            if (+a.children[column].textContent.split(" ")[0] > b.children[column].textContent.split(" ")[0]) return -1
            if (+a.children[column].textContent.split(" ")[0] < b.children[column].textContent.split(" ")[0]) return 1
        })
    }else {
        papers.sort((a, b) => {
            if (a.children[column].textContent > b.children[column].textContent) return -1
            if (a.children[column].textContent < b.children[column].textContent) return 1
        })
    }

    papers.forEach(paper => {
        tableHeader.insertAdjacentElement("afterend", paper)
    })

}

tableHeaderCell.addEventListener("click", () => {
    sortPaper(tableRow, 0)

});

tableHeaderName.addEventListener("click", () => {
    sortPaper(tableRow, 1)

});

tableHeaderDensity.addEventListener("click", () => {
    sortPaper(tableRow, 2)

});

tableHeaderSheetFormat.addEventListener("click", () => {
    sortPaper(tableRow, 3)

});

tableHeaderSheets.addEventListener("click", () => {
    sortPaper(tableRow, 4)

});


// Факты о котиках

const factsAboutCatsHtml = document.querySelector(".facts-about-cats");
const factsAboutCatsAPI = fetch("https://meowfacts.herokuapp.com/?lang=rus-ru")
factsAboutCatsAPI
    .then(res => res.json())
    .then(res => factsAboutCatsHtml.textContent = res.data[0])



