const paperLogs = document.querySelector(".paper-logs");
const paperTable = document.querySelector(".table-paper");

paperLogs.addEventListener("click", () => {
    if (paperLogs.innerText === "История изменений в бумаге") {
        paperLogs.innerText = "Вернуться к бумаге";

        paperTable.insertAdjacentHTML("beforebegin", `
            <div class="col-12 table-paper-logs">
    
                <table class="table table-striped table-hover text-center ">
                    <tr class="table-header table-paper-logs-header">
                        <th scope="col">Дата</th>
                        <th scope="col">До изменений</th>
                        <th scope="col">После изменений</th>
                        <th scope="col">Изменения</th>
                    </tr>                     
                               
                </table>
            </div>
            `);

        fetch("/api/paperLogs").then(res => res.json()).then(
            paperLogsList => {
                const paperTableHeader = document.querySelector(".table-paper-logs-header");
                // console.log(paperLogsList);
                const optionsDate = {

                }
                paperLogsList.forEach(logRow => {
                    // console.log(new Date(logRow.dateCorrection).toLocaleString("ru"))
                    paperTableHeader.insertAdjacentHTML("afterend", `
                    <tr class="table-row" >
                        <td>${new Date(logRow.dateCorrection).toLocaleString("ru")}</td>
                        <td>${logRow.paperOld}</td>
                        <td>${logRow.paperUpdate}</td>
                        <td>${logRow.paperCorrection}</td>                    
                    </tr>
                `);
                })




            }
        );

    }
    else {
        paperLogs.innerText = "История изменений в бумаге";
        document.querySelector(".table-paper-logs").remove();
    }

    paperTable.classList.toggle("hidden");

})

