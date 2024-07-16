
initMap();



async function initMap() {
    // Промис `ymaps3.ready` будет зарезолвлен, когда загрузятся все компоненты основного модуля API
    await ymaps3.ready;

    const {YMap, YMapDefaultSchemeLayer, YMapDefaultFeaturesLayer, YMapControls,  YMapMarker} = ymaps3;
    const {YMapZoomControl, YMapGeolocationControl} = await ymaps3.import('@yandex/ymaps3-controls@0.0.1');
    const {YMapDefaultMarker} = await ymaps3.import('@yandex/ymaps3-markers@0.0.1');
    console.log(YMapDefaultMarker)
    // Иницилиазируем карту
    const map = new YMap(
        // Передаём ссылку на HTMLElement контейнера
        document.getElementById('map'),

        // Передаём параметры инициализации карты
        {
            location: {
                // Координаты центра карты
                center: [82.930305, 55.041054],

                // Уровень масштабирования
                zoom: 17.4,
            }
        }
    );

    // Добавляем слой для отображения схематической карты
    map.addChild(new YMapDefaultSchemeLayer());
    map.addChild(new YMapDefaultFeaturesLayer());


    const controls = new YMapControls({position: 'top left', orientation: 'vertical'});
    controls.addChild(new YMapGeolocationControl({}));
    controls.addChild(new YMapZoomControl({}));
    map.addChild(controls);



    const marker = new YMapDefaultMarker({
        coordinates: [82.930144, 55.041156],
        title: 'АльфаПринт Экспресс',
        subtitle: 'Типография',
        color: '#097cba',
        // draggable: true
    });
    console.log(marker)
    map.addChild(marker);

}