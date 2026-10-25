"use strict";

function csrfHeaders() {
    const token = document.querySelector('meta[name="_csrf"]')?.content;
    const header = document.querySelector('meta[name="_csrf_header"]')?.content;
    return token && header ? {[header]: token} : {};
}

const cuttingResult = document.querySelector(".cutting-result");
const priceResult = document.querySelector(".price-result");
const btnResult = document.getElementById("result");

const priceType = document.getElementById("priceType");
// Характеристики изделия
const widthProduct = document.getElementById("widthProduct");
const heightProduct = document.getElementById("heightProduct");
const chroma = document.getElementById("chroma");
const quantityOfProduct = document.getElementById("quantityOfProduct");
// Характеристики бумаги
const namePaper = document.getElementById("namePaper");
const density = document.getElementById("density");
const widthPaper = document.getElementById("widthPaper");
const heightPaper = document.getElementById("heightPaper");
const cutMarksDistance = document.getElementById("cutMarksDistance");
const multiplicationFactorForLongSheets = document.getElementById("multiplicationFactorForLongSheets");
// Постпечаткая обработака
const nameLamination = document.getElementById("nameLamination");
const microns = document.getElementById("microns");
const cutting = document.getElementById("cutting"); //cutting.checked
const roundingCorners = document.getElementById("roundingCorners"); //roundingCorners.checked
const cuttingHoleBadge = document.getElementById("Cutting a hole on the badge"); //cuttingHoleBadge.checked
const bendingQuantity = document.getElementById("bendingQuantity");
const foldingQuantity = document.getElementById("foldingQuantity");
const perforationQuantity = document.getElementById("perforationQuantity");
const drillingQuantity = document.getElementById("drillingQuantity");

let calculator = {};


// локальная история просчетов (сделать в будущем)
// const cuttingResultHistory = document.querySelector(".cutting-result-history")
// let cuttingResultArr = JSON.parse(localStorage.getItem("cuttingResult")) ;
// if (!cuttingResultArr) cuttingResultArr = [];
// console.log(cuttingResultArr)


btnResult.addEventListener('click', function (e) {
    e.preventDefault();
    const postPrintingProcessing =[];
    calculator.priceType = priceType.value;

    calculator.widthProduct = widthProduct.value;
    calculator.heightProduct = heightProduct.value;
    calculator.chroma = chroma.value;
    calculator.quantityOfProduct = quantityOfProduct.value;

    calculator.namePaper = namePaper.value;
    calculator.density = density.value;
    calculator.widthPaper = widthPaper.value;
    calculator.heightPaper = heightPaper.value;
    calculator.cutMarksDistance = cutMarksDistance.value;
    calculator.multiplicationFactorForLongSheets = multiplicationFactorForLongSheets.value;

    calculator.nameLamination = nameLamination.value;
    calculator.microns = microns.value;
    if (cutting.checked) postPrintingProcessing.push(cutting.value)
    if (roundingCorners.checked) postPrintingProcessing.push(roundingCorners.value)
    if (cuttingHoleBadge.checked) postPrintingProcessing.push(cuttingHoleBadge.value)
    calculator.postPrintingProcessing = postPrintingProcessing;
    calculator.bendingQuantity = bendingQuantity.value;
    calculator.foldingQuantity = foldingQuantity.value;
    calculator.perforationQuantity = perforationQuantity.value;
    calculator.drillingQuantity = drillingQuantity.value;

    fetch("api/calculatorPricesResult", {
        method: "POST",
        body: JSON.stringify(calculator),
        headers: {"Content-Type": "application/json", ...csrfHeaders()}
    })
        .then(res => {
            if (!res.ok) throw new Error(`Calculator request failed: ${res.status}`);
            return res.json();
        })
        .then(calculatorPricesResult => {
            const priceResultHTML = `
                <p>На листе ${widthPaper.value}х${heightPaper.value} мм помещается ${calculatorPricesResult.cuttingResult} шт <br>
                Листов на тираж потребуется - ${parseInt(calculatorPricesResult.quantityOfSheets).toLocaleString('ru-RU')} л <br>
                Стоимость тиража - ${calculatorPricesResult.price} руб <br>
                Стоимость одного изделия - ${calculatorPricesResult.pricePerProduct} руб </p>
            `;
            const cuttingResultHTML = `<b>
                ${widthProduct.value}х${heightProduct.value} мм, ${chroma.value}, ${namePaper.value} ${calculatorPricesResult.density} г, <br>
                ${nameLamination.value === "Без ламинации" ? "": "ламинация " + nameLamination.value.toLowerCase() + " " + calculatorPricesResult.microns + "мкн, <br>" }
                ${bendingQuantity.value > 0 ? bendingQuantity.value + " биг.," : ""}
                ${foldingQuantity.value > 0 ? foldingQuantity.value + " фальц.," : ""}
                ${perforationQuantity.value > 0 ? perforationQuantity.value + " перф.," : ""}
                ${drillingQuantity.value > 0 ? drillingQuantity.value + " отвер.," : ""}
                ${bendingQuantity.value > 0 || foldingQuantity.value > 0 || perforationQuantity.value > 0 || drillingQuantity.value > 0 ? "<br>" : ""}
                ${postPrintingProcessing[1] != null ? postPrintingProcessing[1].toLowerCase() : ""}
                ${postPrintingProcessing[2] != null ? ", " + postPrintingProcessing[2].toLowerCase() : ""}
                ${postPrintingProcessing[0] != null ? (postPrintingProcessing.length > 1 ? ", " : "" )+ postPrintingProcessing[0].toLowerCase() : ""}
                </b>
            `;
            priceResult.innerHTML = priceResultHTML;
            cuttingResult.innerHTML = cuttingResultHTML;
            if (density.value !== calculatorPricesResult.density) density.value = calculatorPricesResult.density;
            if (microns.value !== calculatorPricesResult.microns) microns.value = calculatorPricesResult.microns;
        })
        .catch(error => console.error(error));
})




function resetLocalStorage() {
    localStorage.removeItem("cuttingResult")
}
