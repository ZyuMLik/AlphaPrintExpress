const time = document.querySelector(".time");

const options = {
    year: "numeric",
    month: "numeric",
    day: "numeric",
    weekday: "short",
    hour: "numeric",
    minute: "numeric",


}

time.textContent = `Сегодня: ${Intl.DateTimeFormat(navigator.local, options).format(new Date())}  `
setInterval(function () {
    time.textContent = `Сегодня: ${Intl.DateTimeFormat(navigator.local, options).format(new Date())}  `
}, 10000)


// Погода
const weather = document.querySelector(".weather");
// const modalWeather = document.querySelector(".modal-weather")


const gismeteoAPI =
    fetch(`https://api.open-meteo.com/v1/forecast?latitude=55.041156&longitude=82.930144&current=temperature_2m,wind_speed_10m,relative_humidity_2m,rain,cloud_cover&wind_speed_unit=ms`
        );
gismeteoAPI
    .then(res => res.json())
    .then(res => {
            weather.innerHTML = `,     ${res.current.temperature_2m}°C
            <div class="modal-weather hidden position-absolute top-5 start-30">
                modal-weather
            </div>`
            const modalWeather = document.querySelector(".modal-weather")
            modalWeather.innerHTML = `Влажность: ${res.current.relative_humidity_2m}% <br>
                                        Ветер: ${res.current.wind_speed_10m} м/с <br>
                                        Облачность: ${res.current.cloud_cover}%`
            weather.addEventListener("mouseover", () => {
            modalWeather.classList.remove("hidden")
        })
        weather.addEventListener("mouseleave", () => {
            modalWeather.classList.add("hidden")
        })
        }
    )





