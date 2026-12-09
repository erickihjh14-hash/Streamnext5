const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const DATABASE_ID = "ai-studio-android-cinehub-b696c1bc-0d74-4579-9d4a-68211c81828e";
const ALICE_UID = "alice_123";
const BOB_UID = "bob_456";

const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function validSourcePayload(uid = ALICE_UID) {
  const ts = new Date(Date.now() - 2000);
  return {
    userId: uid,
    name: "CineIndy",
    url: "https://cineindy.example.org",
    category: "Películas",
    description: "Cine independiente",
    accentHex: "#E50914",
    isFavorite: false,
    useDesktopMode: false,
    itemSelector: "",
    titleSelector: "",
    posterSelector: "",
    linkSelector: "",
    createdAt: ts,
    updatedAt: ts,
  };
}

function validBookmarkPayload(uid = ALICE_UID) {
  const ts = new Date(Date.now() - 2000);
  return {
    userId: uid,
    title: "Cortometraje Nocturno",
    url: "https://cineindy.example.org/watch/123",
    sourceName: "CineIndy",
    posterUrl: "https://cineindy.example.org/poster.jpg",
    mediaType: "movie",
    category: "Para ver",
    notes: "Recomendado",
    isWatched: false,
    isFavorite: true,
    lastOpenedAtMillis: 0,
    createdAt: ts,
    updatedAt: ts,
  };
}

function validHistoryPayload(uid = ALICE_UID) {
  const ts = new Date(Date.now() - 2000);
  return {
    userId: uid,
    title: "Película Nocturna",
    detailUrl: "https://cineindy.example.org/watch/123",
    streamUrl: "https://cdn.cineindy.example.org/hls/master.m3u8",
    posterUrl: "https://cineindy.example.org/poster.jpg",
    sourceName: "CineIndy",
    mediaType: "movie",
    episodeLabel: "",
    positionMs: 120000,
    durationMs: 5400000,
    watchedAtMillis: Date.now() - 1000,
    createdAt: ts,
    updatedAt: ts,
  };
}

function validHostedMediaPayload(uid = ALICE_UID, mediaType = "movie") {
  const ts = new Date(Date.now() - 2000);
  return {
    userId: uid,
    title: mediaType === "series" ? "Serie Propia HD" : "Película Propia 4K",
    mediaType,
    streamUrl: "https://cdn.example.org/videos/pelicula.m3u8",
    vidhideUrl: "https://vidhidepro.com/v/abc123xyz",
    backupStreamUrl: "https://dhtpre.com/e/abc123xyz",
    posterUrl: "https://cdn.example.org/posters/p1.jpg",
    synopsis: "Guardada en mi servidor personal.",
    year: "2025",
    qualityLabel: "1080p VidHide",
    originPageUrl: "https://cuevana.example.org/ver/pelicula",
    sourceLabel: "Mi Servidor · VidHide",
    pinned: false,
    episodeCount: 0,
    createdAt: ts,
    updatedAt: ts,
  };
}

function validHostedEpisodePayload(uid = ALICE_UID, mediaId = "hm_series_1") {
  const ts = new Date(Date.now() - 2000);
  return {
    userId: uid,
    mediaId,
    seasonNumber: 1,
    episodeNumber: 1,
    title: "Capítulo 1: El Comienzo",
    streamUrl: "https://vidhidepro.com/e/ep01xyz",
    vidhideUrl: "https://vidhidepro.com/e/ep01xyz",
    createdAt: ts,
    updatedAt: ts,
  };
}

before(async () => {
  const rules = fs.readFileSync("./firestore.rules", "utf8");
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules,
      host: emulatorHost,
      port: emulatorPort,
    },
  });
});

after(async () => {
  if (testEnv) {
    await testEnv.cleanup();
  }
});

beforeEach(async () => {
  if (testEnv) {
    await testEnv.clearFirestore();
  }
});

test("Unauthenticated user cannot list or write sources or bookmarks", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore(DATABASE_ID);
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("sources").get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("bookmarks").get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("sources").doc("src_1").set(validSourcePayload()));
});

test("Owner can create, list, update, and delete valid source", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore(DATABASE_ID);
  const ref = aliceDb.collection("users").doc(ALICE_UID).collection("sources").doc("src_1");
  await assertSucceeds(ref.set(validSourcePayload(ALICE_UID)));
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).collection("sources").get());
  await assertSucceeds(ref.update({ isFavorite: true, updatedAt: new Date(Date.now() - 1000) }));
  await assertSucceeds(ref.delete());
});

test("Owner can create, update, and delete valid bookmark", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore(DATABASE_ID);
  const ref = aliceDb.collection("users").doc(ALICE_UID).collection("bookmarks").doc("bm_1");
  await assertSucceeds(ref.set(validBookmarkPayload(ALICE_UID)));
  await assertSucceeds(ref.update({ isWatched: true, updatedAt: new Date(Date.now() - 1000) }));
  await assertSucceeds(ref.update({ lastOpenedAtMillis: 1700000000000, updatedAt: new Date(Date.now() - 1000) }));
  await assertSucceeds(ref.delete());
});

test("Cross-user access to sources and bookmarks is denied", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore(DATABASE_ID);
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore(DATABASE_ID);
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).collection("sources").doc("src_1").set(validSourcePayload(ALICE_UID)));
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).collection("bookmarks").doc("bm_1").set(validBookmarkPayload(ALICE_UID)));

  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("sources").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("sources").doc("src_1").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("bookmarks").doc("bm_1").delete());
});

test("Rejects shadow fields, invalid URL scheme, invalid mediaType, and uid spoofing", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore(DATABASE_ID);
  const sourcesCol = aliceDb.collection("users").doc(ALICE_UID).collection("sources");
  const bookmarksCol = aliceDb.collection("users").doc(ALICE_UID).collection("bookmarks");

  await assertFails(sourcesCol.doc("src_ghost").set({ ...validSourcePayload(ALICE_UID), isAdmin: true }));
  await assertFails(sourcesCol.doc("src_js").set({ ...validSourcePayload(ALICE_UID), url: "javascript:alert(1)" }));
  await assertFails(sourcesCol.doc("src_spoof").set(validSourcePayload(BOB_UID)));
  await assertFails(bookmarksCol.doc("bm_bad_type").set({ ...validBookmarkPayload(ALICE_UID), mediaType: "podcast" }));
});

test("Owner can create, update, list, and delete watch history; cross-user and unauth are denied", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore(DATABASE_ID);
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("history").get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("history").doc("hist_1").set(validHistoryPayload(ALICE_UID)));

  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore(DATABASE_ID);
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore(DATABASE_ID);
  const ref = aliceDb.collection("users").doc(ALICE_UID).collection("history").doc("hist_1");

  await assertSucceeds(ref.set(validHistoryPayload(ALICE_UID)));
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).collection("history").get());
  await assertSucceeds(ref.update({ positionMs: 240000, durationMs: 5400000, watchedAtMillis: Date.now(), updatedAt: new Date(Date.now() - 500) }));

  // Bob cannot read or delete Alice's history
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("history").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("history").doc("hist_1").delete());

  // Negative positionMs or shadow key rejected
  await assertFails(aliceDb.collection("users").doc(ALICE_UID).collection("history").doc("hist_bad").set({ ...validHistoryPayload(ALICE_UID), positionMs: -10 }));
  await assertFails(aliceDb.collection("users").doc(ALICE_UID).collection("history").doc("hist_extra").set({ ...validHistoryPayload(ALICE_UID), admin: true }));

  await assertSucceeds(ref.delete());
});

test("Owner can CRUD hosted_media and episodes; cross-user, unauth, and invalid payloads are denied", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore(DATABASE_ID);
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("hosted_media").get());
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("hosted_media").doc("hm_1").set(validHostedMediaPayload(ALICE_UID))
  );

  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore(DATABASE_ID);
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore(DATABASE_ID);
  const mediaRef = aliceDb.collection("users").doc(ALICE_UID).collection("hosted_media").doc("hm_series_1");

  await assertSucceeds(mediaRef.set(validHostedMediaPayload(ALICE_UID, "series")));
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).collection("hosted_media").get());
  await assertSucceeds(mediaRef.update({ pinned: true, updatedAt: new Date(Date.now() - 500) }));

  const epRef = mediaRef.collection("episodes").doc("ep_1");
  await assertSucceeds(epRef.set(validHostedEpisodePayload(ALICE_UID, "hm_series_1")));
  await assertSucceeds(mediaRef.update({ episodeCount: 1, updatedAt: new Date(Date.now() - 400) }));
  await assertSucceeds(mediaRef.collection("episodes").get());
  await assertSucceeds(
    epRef.update({
      seasonNumber: 1,
      episodeNumber: 1,
      title: "Capítulo 1 Editado",
      streamUrl: "https://dhtpre.com/e/ep01xyz",
      vidhideUrl: "https://dhtpre.com/e/ep01xyz",
      updatedAt: new Date(Date.now() - 300),
    })
  );

  // Bob cannot read, write, or delete Alice's hosted_media or episodes
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("hosted_media").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("hosted_media").doc("hm_series_1").delete());
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("hosted_media").doc("hm_series_1").collection("episodes").get()
  );
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("hosted_media").doc("hm_series_1").collection("episodes").doc("ep_1").delete()
  );

  // Rejects shadow keys, invalid stream URLs, invalid mediaType, mismatched mediaId, out-of-range seasonNumber
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("hosted_media").doc("hm_bad_1").set({
      ...validHostedMediaPayload(ALICE_UID),
      mediaType: "live",
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("hosted_media").doc("hm_bad_2").set({
      ...validHostedMediaPayload(ALICE_UID),
      streamUrl: "ftp://insecure.example.org/movie.mp4",
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("hosted_media").doc("hm_bad_3").set({
      ...validHostedMediaPayload(ALICE_UID),
      isAdmin: true,
    })
  );
  await assertFails(
    mediaRef.collection("episodes").doc("ep_bad_1").set(validHostedEpisodePayload(ALICE_UID, "wrong_media_id"))
  );
  await assertFails(
    mediaRef.collection("episodes").doc("ep_bad_2").set({
      ...validHostedEpisodePayload(ALICE_UID, "hm_series_1"),
      seasonNumber: 0,
    })
  );

  await assertSucceeds(epRef.delete());
  await assertSucceeds(mediaRef.delete());
});
