(() => {
  'use strict';
  const now = new Date();
  const month = now.getMonth();
  const day = now.getDate();
  const preview = new URLSearchParams(location.search).get('winter');
  const inSeason = month === 11 || (month === 0 && day <= 31);
  if (preview === '0' || (preview !== '1' && !inSeason)) return;

  document.body.classList.add('ape-winter');
  if (window.matchMedia('(prefers-reduced-motion: reduce)').matches) return;

  const snow = document.createElement('div');
  snow.className = 'ape-winter-snow';
  snow.setAttribute('aria-hidden', 'true');
  const fragment = document.createDocumentFragment();

  for (let i = 0; i < 18; i++) {
    const flake = document.createElement('span');
    flake.className = 'ape-winter-flake';
    flake.textContent = i % 2 ? '❅' : '❄';
    flake.style.setProperty('--x', (3 + Math.random() * 94) + '%');
    flake.style.setProperty('--size', (9 + Math.random() * 9) + 'px');
    flake.style.setProperty('--duration', (17 + Math.random() * 15) + 's');
    flake.style.setProperty('--delay', (-Math.random() * 32) + 's');
    flake.style.setProperty('--drift', ((Math.random() - .5) * 90) + 'px');
    fragment.appendChild(flake);
  }
  snow.appendChild(fragment);
  document.body.appendChild(snow);
})();
