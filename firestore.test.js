const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_123";
const BOB_UID = "bob_456";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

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

function buildSharePayload(ownerId, shareId, overrides = {}) {
  const past = new Date(Date.now() - 1000);
  const future = new Date(Date.now() + 24 * 60 * 60 * 1000);
  return {
    shareId,
    ownerId,
    deviceName: "Pixel 9 Pro",
    payloadType: "FILE",
    fileName: "presentation.pdf",
    mimeType: "application/pdf",
    totalBytes: 1048576,
    chunkSize: 524288,
    totalChunks: 2,
    uploadedChunks: 0,
    status: "UPLOADING",
    shareUrl: `https://hypershare.app/s/${shareId}`,
    expiresAt: future,
    storageMode: "LOCAL_BLOB",
    edgeTokenHint: "cf-local-verified",
    createdAt: past,
    updatedAt: past,
    ...overrides,
  };
}

test("Unauthenticated user: cannot read or write users or shares", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("shares").get());
  await assertFails(unauthDb.collection("shares").doc("share_001").get());
  await assertFails(
    unauthDb.collection("shares").doc("share_001").set(buildSharePayload(ALICE_UID, "share_001"))
  );
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).get());
});

test("UserSession: owner can create and update session; cross-user read/write denied", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const past = new Date(Date.now() - 1000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      deviceName: "Pixel 9 Pro",
      cloudflareVerified: true,
      edgeMode: "LOCAL_FALLBACK",
      edgeSessionHint: "verified-hash",
      createdAt: past,
      updatedAt: past,
    })
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      deviceName: "Pixel 9 Fold",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Cross-user access fails
  await assertFails(bobDb.collection("users").doc(ALICE_UID).get());
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).update({
      deviceName: "Hijacked",
      updatedAt: new Date(Date.now() - 500),
    })
  );
});

test("ShareRecord: owner create, chunk progress update, and READY transition succeed", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const docRef = aliceDb.collection("shares").doc("share_abc_123");

  await assertSucceeds(docRef.set(buildSharePayload(ALICE_UID, "share_abc_123")));

  // Chunk 1 uploaded
  await assertSucceeds(
    docRef.update({
      uploadedChunks: 1,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Chunk 2 uploaded -> READY
  await assertSucceeds(
    docRef.update({
      uploadedChunks: 2,
      status: "READY",
      updatedAt: new Date(Date.now() - 200),
    })
  );

  // Mark EXPIRED -> terminal
  await assertSucceeds(
    docRef.update({
      status: "EXPIRED",
      updatedAt: new Date(Date.now() - 100),
    })
  );

  // Further mutation after terminal EXPIRED fails
  await assertFails(
    docRef.update({
      status: "CANCELLED",
      updatedAt: new Date(Date.now() - 50),
    })
  );
});

test("ShareRecord: reject ghost docId field, spoofed ownerId, oversized strings, and tampered timestamps", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();

  // Reject ghost docId field (@DocumentId parity)
  await assertFails(
    aliceDb
      .collection("shares")
      .doc("share_ghost")
      .set(buildSharePayload(ALICE_UID, "share_ghost", { docId: "share_ghost" }))
  );

  // Reject spoofed ownerId
  await assertFails(
    aliceDb
      .collection("shares")
      .doc("share_spoof")
      .set(buildSharePayload(BOB_UID, "share_spoof"))
  );

  // Reject future createdAt (clock skew guard)
  await assertFails(
    aliceDb
      .collection("shares")
      .doc("share_future")
      .set(
        buildSharePayload(ALICE_UID, "share_future", {
          createdAt: new Date(Date.now() + 60000),
        })
      )
  );

  // Reject oversized textPayload (> 32768)
  await assertFails(
    aliceDb
      .collection("shares")
      .doc("share_bigtext")
      .set(
        buildSharePayload(ALICE_UID, "share_bigtext", {
          payloadType: "TEXT",
          textPayload: "a".repeat(32769),
          chunkSize: 0,
          totalChunks: 0,
          uploadedChunks: 0,
        })
      )
  );
});

test("ShareRecord: owner list query succeeds; unfiltered list fails; receiver get allowed only when READY", async () => {
  await testEnv.withSecurityRulesDisabled(async (context) => {
    const db = context.firestore();
    await db
      .collection("shares")
      .doc("share_uploading")
      .set(buildSharePayload(ALICE_UID, "share_uploading", { status: "UPLOADING" }));
    await db
      .collection("shares")
      .doc("share_ready")
      .set(buildSharePayload(ALICE_UID, "share_ready", { status: "READY", uploadedChunks: 2 }));
  });

  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();

  // Owner filtered list succeeds
  await assertSucceeds(aliceDb.collection("shares").where("ownerId", "==", ALICE_UID).get());

  // Unfiltered list fails for everyone
  await assertFails(aliceDb.collection("shares").get());
  await assertFails(bobDb.collection("shares").get());

  // Receiver cannot get UPLOADING share owned by Alice
  await assertFails(bobDb.collection("shares").doc("share_uploading").get());

  // Receiver CAN get READY share by exact shareId
  await assertSucceeds(bobDb.collection("shares").doc("share_ready").get());

  // Receiver CANNOT update or delete Alice's READY share
  await assertFails(
    bobDb.collection("shares").doc("share_ready").update({ status: "CANCELLED" })
  );
  await assertFails(bobDb.collection("shares").doc("share_ready").delete());
});
