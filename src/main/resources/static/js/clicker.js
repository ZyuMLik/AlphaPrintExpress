// const click = document.querySelector(".click");
const body = document.querySelector("body")
const click = document.createElement("button")
click.classList.add("click")
click.textContent = `Количество кликов: 0`
click.style.height = "50px";
click.style.width = "250px";
const startClick = document.querySelector(".start");
startClick.style.height = "50px";
startClick.style.width = "250px";
startClick.style.display = "flex"
startClick.style.justifyContent = "center";
startClick.style.alignItems = "center";

let counter = 1;
startClick.addEventListener("click", function () {
    startClick.remove();
    body.insertAdjacentElement("afterbegin", click)

    let timeOff = 60;
    const timer = setInterval(function () {
        console.log(timeOff);
        if (timeOff === 0) {
            clearInterval(timer);
        }
        timeOff--;

    }, 1000);


    setTimeout(function () {
        alert(`Вы успели кликнуть ${counter} раз`);
        clearInterval(timer);

        click.remove();
        body.insertAdjacentElement("afterbegin", startClick)
        counter = 1;
        click.textContent = `Количество кликов: 0`
    }, 1000 * 5);
})

click.addEventListener("click", function () {
    counter++;
    click.textContent = `Количество кликов: ${counter}`;


})
