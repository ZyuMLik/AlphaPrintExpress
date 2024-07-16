"use strict";

const cuttingResult = document.querySelector(".cutting-result");
const cuttingResultHistory = document.querySelector(".cutting-result-history")
const btnResult = document.getElementById("result")

let cuttingResultArr = JSON.parse(localStorage.getItem("cuttingResult")) ;
if (!cuttingResultArr) cuttingResultArr = [];
console.log(cuttingResultArr)


btnResult.addEventListener('click', function (e) {
    // e.preventDefault();
    cuttingResultArr.push(cuttingResult.innerText)
    localStorage.setItem("cuttingResult", JSON.stringify(cuttingResultArr))
    console.log(JSON.stringify(cuttingResultArr))


})


console.log(localStorage.getItem("cuttingResult"))
// cuttingResultHistory.innerHtml = cuttingResultArr[0];


function resetLocalStorage() {
    localStorage.removeItem("cuttingResult")
}