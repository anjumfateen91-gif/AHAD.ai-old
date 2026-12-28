const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_ahad_1";
const BOB_UID = "bob_ahad_2";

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

test("Unauthenticated users cannot read or write any AHAD AI data", async () => {
  const db = testEnv.unauthenticatedContext().firestore();
  const now = new Date(Date.now() - 1000);

  await assertFails(db.collection(`users/${ALICE_UID}/conversations`).get());
  await assertFails(
    db.collection(`users/${ALICE_UID}/settings`).doc("preferences").set({
      userId: ALICE_UID,
      personality: "ASSISTANT",
      language: "AUTO",
      engineMode: "BALANCED",
      themeMode: "CYBER_DARK",
      autoReadTts: false,
      webSearchDefault: false,
      customInstructions: "",
      createdAt: now,
      updatedAt: now,
    })
  );
});

test("Owner can manage preferences; cross-user access and invalid enums fail", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const created = new Date(Date.now() - 5000);
  const prefsRef = aliceDb.collection(`users/${ALICE_UID}/settings`).doc("preferences");

  await assertSucceeds(
    prefsRef.set({
      userId: ALICE_UID,
      personality: "BENGALI_FRIEND",
      language: "BENGALI",
      engineMode: "LITE_FAST",
      themeMode: "CYBER_DARK",
      autoReadTts: true,
      webSearchDefault: true,
      customInstructions: "Speak warmly in Bengali and English.",
      createdAt: created,
      updatedAt: created,
    })
  );

  await assertSucceeds(
    prefsRef.update({
      personality: "CODER",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Reject cross-user read and write
  await assertFails(
    bobDb.collection(`users/${ALICE_UID}/settings`).doc("preferences").get()
  );
  await assertFails(
    bobDb.collection(`users/${ALICE_UID}/settings`).doc("preferences").update({
      personality: "CUSTOM",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Reject immutable createdAt mutation
  await assertFails(
    prefsRef.update({
      createdAt: new Date(Date.now() - 1000),
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Reject shadow ghost field
  await assertFails(
    prefsRef.update({
      isAdmin: true,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Reject future timestamp
  await assertFails(
    prefsRef.update({
      personality: "TEACHER",
      updatedAt: new Date(Date.now() + 60000),
    })
  );
});

test("Owner can list empty conversations, create/update/delete thread and messages", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const created = new Date(Date.now() - 10000);

  // Empty subcollection list must succeed
  await assertSucceeds(
    aliceDb.collection(`users/${ALICE_UID}/conversations`).orderBy("updatedAt", "desc").get()
  );

  const convRef = aliceDb.collection(`users/${ALICE_UID}/conversations`).doc("conv_1");
  await assertSucceeds(
    convRef.set({
      userId: ALICE_UID,
      title: "Bengali Greeting",
      preview: "আসসালামু আলাইকুম AHAD AI",
      personality: "ASSISTANT",
      messageCount: 1,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Reject extra @DocumentId field `id`
  await assertFails(
    aliceDb.collection(`users/${ALICE_UID}/conversations`).doc("conv_bad").set({
      id: "conv_bad",
      userId: ALICE_UID,
      title: "Bad Doc",
      preview: "",
      personality: "ASSISTANT",
      messageCount: 0,
      createdAt: created,
      updatedAt: created,
    })
  );

  const msgRef = convRef.collection("messages").doc("msg_1");
  await assertSucceeds(
    msgRef.set({
      userId: ALICE_UID,
      role: "user",
      text: "Hello AHAD AI!",
      messageType: "TEXT",
      attachmentName: "notes.txt",
      attachmentMime: "text/plain",
      createdAt: created,
    })
  );

  const replyRef = convRef.collection("messages").doc("msg_2");
  await assertSucceeds(
    replyRef.set({
      userId: ALICE_UID,
      role: "model",
      text: "Hi! How can I help?",
      messageType: "TEXT",
      modelUsed: "gemini-4-hydrogen",
      sources: ["https://example.com"],
      createdAt: created,
    })
  );

  await assertSucceeds(
    replyRef.update({
      text: "Updated streaming response.",
      modelUsed: "gemini-3.5-flash-lite",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Reject role mutation
  await assertFails(
    replyRef.update({
      role: "user",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Cross-user denied on conversation & messages
  await assertFails(bobDb.collection(`users/${ALICE_UID}/conversations`).get());
  await assertFails(
    bobDb.collection(`users/${ALICE_UID}/conversations/conv_1/messages`).get()
  );

  await assertSucceeds(
    convRef.update({
      preview: "Updated streaming response.",
      messageCount: 2,
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertSucceeds(convRef.delete());
});
