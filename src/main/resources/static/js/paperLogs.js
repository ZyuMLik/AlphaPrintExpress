const paperLogs = document.querySelector(".paper-logs");
const paperTable = document.querySelector(".table-paper");

if (!paperLogs || !paperTable) {
    // The journal control is intentionally absent for users without read access.
} else {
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

        fetch("/api/paperLogs").then(res => {
            if (!res.ok) throw new Error(`Paper log request failed: ${res.status}`);
            return res.json();
        }).then(
            paperLogsList => {
                const paperTableHeader = document.querySelector(".table-paper-logs-header");
                paperLogsList.forEach(logRow => {
                    const row = document.createElement("tr");
                    row.className = "table-row";

                    const dateCell = document.createElement("td");
                    dateCell.textContent = new Date(logRow.dateCorrection).toLocaleString("ru");
                    row.append(dateCell);

                    [logRow.paperOld, logRow.paperUpdate, logRow.paperCorrection].forEach(value => {
                        const cell = document.createElement("td");
                        appendLogText(cell, value);
                        row.append(cell);
                    });

                    paperTableHeader.insertAdjacentElement("afterend", row);
                });
            }
        ).catch(error => {
            document.querySelector(".table-paper-logs")?.remove();
            paperLogs.innerText = "История изменений в бумаге";
            paperTable.classList.remove("hidden");
            console.error(error);
        });

    }
    else {
        paperLogs.innerText = "История изменений в бумаге";
        document.querySelector(".table-paper-logs").remove();
    }

    paperTable.classList.toggle("hidden");

})
}

// Журнал исторически хранит переносы как literal "<br>". Преобразуем только
// этот маркер, а весь остальной текст добавляем как текстовый узел.
function appendLogText(container, value) {
    String(value ?? "").split("<br>").forEach((part, index) => {
        if (index > 0) container.append(document.createElement("br"));
        container.append(document.createTextNode(part));
    });
}

