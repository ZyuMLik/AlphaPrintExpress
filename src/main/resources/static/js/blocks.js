const time = document.querySelector(".time");

if (time) {
    const options = {
        year: "numeric",
        month: "numeric",
        day: "numeric",
        weekday: "short",
        hour: "numeric",
        minute: "numeric"
    };
    const format = Intl.DateTimeFormat(navigator.local, options);
    const updateTime = () => {
        time.textContent = `Сегодня: ${format.format(new Date())}  `;
    };
    updateTime();
    setInterval(updateTime, 10000);
}

const weather = document.querySelector(".weather");

if (weather) {
    fetch("https://api.open-meteo.com/v1/forecast?latitude=55.041156&longitude=82.930144&current=temperature_2m,wind_speed_10m,relative_humidity_2m,rain,cloud_cover&wind_speed_unit=ms")
        .then(response => {
            if (!response.ok) throw new Error("Weather request failed");
            return response.json();
        })
        .then(data => {
            const current = data?.current;
            if (!current || typeof current !== "object" || Array.isArray(current)) {
                throw new Error("Invalid weather response");
            }

            const modal = document.createElement("div");
            modal.className = "modal-weather hidden position-absolute top-5 start-30";
            modal.append(
                `Влажность: ${weatherReading(current.relative_humidity_2m)}%`, document.createElement("br"),
                `Ветер: ${weatherReading(current.wind_speed_10m)} м/с`, document.createElement("br"),
                `Облачность: ${weatherReading(current.cloud_cover)}%`
            );
            weather.replaceChildren(`, ${weatherReading(current.temperature_2m)}°C`, modal);
            weather.addEventListener("mouseover", () => modal.classList.remove("hidden"));
            weather.addEventListener("mouseleave", () => modal.classList.add("hidden"));
        })
        .catch(() => {
            weather.textContent = ", погода недоступна";
        });
}

function weatherReading(value) {
    if (typeof value === "string" && value.trim()) return value;
    return Number.isFinite(value) ? String(value) : "--";
}





