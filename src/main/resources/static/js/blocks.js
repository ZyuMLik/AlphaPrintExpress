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

