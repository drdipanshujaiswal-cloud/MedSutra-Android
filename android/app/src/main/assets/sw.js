const CACHE_NAME = 'medsutra-v23-locked-v6';
const ASSETS = [
  "./",
  "./index.html",
  "./manifest.json",
  "./icon.svg",
  "./Chapters/1.-Human-Anatomy-and-Physiology/Human_Anatomy_and_Physiology_sonic_book.html",
  "./Chapters/1.-Human-Anatomy-and-Physiology/Human_Anatomy_and_Physiology_LineLens.html",
  "./Chapters/1.-Human-Anatomy-and-Physiology/Human_Anatomy_and_Physiology_MemoKey.html",
  "./Chapters/CH01/CH01_Jeev_Jagat_BioCode.html",
  "./Chapters/CH01/CH01_Jeev_Jagat_SonicBook.html",
  "./Chapters/CH01/CH01_Jeev_Jagat_ExamArena.html",
  "./Chapters/CH01/CH01_Jeev_Jagat_LineLens.html",
  "./Chapters/CH01/CH01_Jeev_Jagat_MemoKey.html",
  "./Chapters/CH01/CH01_Jeev_Jagat_PYQVault.html",
  "./Chapters/CH02/CH02_Jeev_Jagat_Ka_Vargikaran_BioCode.html",
  "./Chapters/CH02/CH02_Jeev_Jagat_Ka_Vargikaran_SonicBook.html",
  "./Chapters/CH02/CH02_Jeev_Jagat_Ka_Vargikaran_ExamArena.html",
  "./Chapters/CH02/CH02_Jeev_Jagat_Ka_Vargikaran_LineLens.html",
  "./Chapters/CH02/CH02_Jeev_Jagat_Ka_Vargikaran_MemoKey.html",
  "./Chapters/CH02/CH02_Jeev_Jagat_Ka_Vargikaran_PYQVault.html",
  "./Chapters/CH03/Plant_Kingdom_BioCode.html",
  "./Chapters/CH03/Plant_Kingdom_sonicbook.html",
  "./Chapters/CH03/Plant_Kingdom_ExamArena.html",
  "./Chapters/CH03/Plant_Kingdom_LineLens.html",
  "./Chapters/CH03/Plant_Kingdom_MemoKey.html",
  "./Chapters/CH03/Plant_Kingdom_PYQVault.html",
  "./Chapters/CH04/Biology_Animal_Kingdom_BioCode.html",
  "./Chapters/CH04/Animal_Kingdom_sonic_book.html",
  "./Chapters/CH04/Animal_Kingdom_ExamArena.html",
  "./Chapters/CH04/Animal_Kingdom_LineLens.html",
  "./Chapters/CH04/Animal_Kingdom_MemoKey.html",
  "./Chapters/CH04/Animal_Kingdom_PYQVault.html",
  "./Osteology_of_Head_and_NeckSonicNotes.html",
  "./Osteology_of_Head_and_NeckSonicBook.html"
];

self.addEventListener('install', (event) => {
  event.waitUntil(
    caches.open(CACHE_NAME)
      .then((cache) => cache.addAll(ASSETS))
      .catch(() => null)
      .then(() => self.skipWaiting())
  );
});

self.addEventListener('activate', (event) => {
  event.waitUntil(
    caches.keys().then((keys) =>
      Promise.all(keys.filter((k) => k !== CACHE_NAME).map((k) => caches.delete(k)))
    ).then(() => caches.open(CACHE_NAME).then((cache) => {
      const validSet = new Set(ASSETS.map((p) => new URL(p, self.location.href).pathname));
      return cache.keys().then((reqs) => Promise.all(reqs.map((req) => {
        const pn = new URL(req.url).pathname;
        return validSet.has(pn) ? null : cache.delete(req);
      })));
    })).then(() => self.clients.claim())
  );
});

self.addEventListener('fetch', (event) => {
  if (event.request.method !== 'GET') return;
  const reqUrl = new URL(event.request.url);
  if (reqUrl.origin !== self.location.origin) return;

  event.respondWith(
    caches.match(event.request).then((cached) => {
      const networkFetch = fetch(event.request).then((resp) => {
        if (resp && resp.status === 200) {
          const copy = resp.clone();
          caches.open(CACHE_NAME).then((cache) => cache.put(event.request, copy));
        }
        return resp;
      }).catch(() => cached || caches.match('./index.html'));
      return cached || networkFetch;
    })
  );
});
