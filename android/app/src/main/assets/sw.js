const CACHE_NAME = 'medsutra-core-v3';

const PRECACHE_ASSETS = [
  './',
  './index.html',
  './manifest.json',
  './icon.svg',
  './Chapters/1.-Human-Anatomy-and-Physiology/Human_Anatomy_and_Physiology_LineLens.html',
  './Chapters/1.-Human-Anatomy-and-Physiology/Human_Anatomy_and_Physiology_MemoKey.html',
  './Chapters/1.-Human-Anatomy-and-Physiology/Human_Anatomy_and_Physiology_sonic_book.html',
  './Chapters/CH01/CH01_Jeev_Jagat_BioCode.html',
  './Chapters/CH01/CH01_Jeev_Jagat_ExamArena.html',
  './Chapters/CH01/CH01_Jeev_Jagat_LineLens.html',
  './Chapters/CH01/CH01_Jeev_Jagat_MemoKey.html',
  './Chapters/CH01/CH01_Jeev_Jagat_PYQVault.html',
  './Chapters/CH01/CH01_Jeev_Jagat_SonicBook.html',
  './Chapters/CH02/CH02_Jeev_Jagat_Ka_Vargikaran_BioCode.html',
  './Chapters/CH02/CH02_Jeev_Jagat_Ka_Vargikaran_ExamArena.html',
  './Chapters/CH02/CH02_Jeev_Jagat_Ka_Vargikaran_LineLens.html',
  './Chapters/CH02/CH02_Jeev_Jagat_Ka_Vargikaran_MemoKey.html',
  './Chapters/CH02/CH02_Jeev_Jagat_Ka_Vargikaran_PYQVault.html',
  './Chapters/CH02/CH02_Jeev_Jagat_Ka_Vargikaran_SonicBook.html',
  './Chapters/CH03/Plant_Kingdom_BioCode.html',
  './Chapters/CH03/Plant_Kingdom_ExamArena.html',
  './Chapters/CH03/Plant_Kingdom_LineLens.html',
  './Chapters/CH03/Plant_Kingdom_MemoKey.html',
  './Chapters/CH03/Plant_Kingdom_PYQVault.html',
  './Chapters/CH03/Plant_Kingdom_sonicbook.html',
  './Chapters/CH04/Animal_Kingdom_ExamArena.html',
  './Chapters/CH04/Animal_Kingdom_LineLens.html',
  './Chapters/CH04/Animal_Kingdom_MemoKey.html',
  './Chapters/CH04/Animal_Kingdom_PYQVault.html',
  './Chapters/CH04/Animal_Kingdom_sonic_book.html',
  './Chapters/CH04/Biology_Animal_Kingdom_BioCode.html',
  './Osteology_of_Head_and_NeckSonicBook.html',
  './Osteology_of_Head_and_NeckSonicNotes.html'
];

self.addEventListener('install', (event) => {
  event.waitUntil(
    caches.open(CACHE_NAME).then((cache) => cache.addAll(PRECACHE_ASSETS))
  );
  self.skipWaiting();
});

self.addEventListener('activate', (event) => {
  event.waitUntil(
    caches.keys().then((keys) =>
      Promise.all(
        keys
          .filter((key) => key !== CACHE_NAME)
          .map((key) => caches.delete(key))
      )
    ).then(() => self.clients.claim())
  );
});

self.addEventListener('fetch', (event) => {
  const req = event.request;
  if (req.method !== 'GET') return;

  const url = new URL(req.url);
  if (url.origin !== self.location.origin) {
    return;
  }

  event.respondWith(
    caches.match(req).then((cached) => {
      if (cached) return cached;
      return fetch(req)
        .then((res) => {
          if (res && res.ok) {
            const copy = res.clone();
            caches.open(CACHE_NAME).then((cache) => cache.put(req, copy));
          }
          return res;
        })
        .catch(() => caches.match('./index.html'));
    })
  );
});
