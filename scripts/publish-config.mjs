// Writes appConfig/latest in Firestore (clients cannot write it; the Admin SDK can).
// Usage: node scripts/publish-config.mjs <versionCode> <versionName> <apkUrl> [notes]
// Auth: GOOGLE_APPLICATION_CREDENTIALS must point at a Firebase service-account JSON.
import { createRequire } from "node:module";
const require = createRequire(import.meta.url);
const { initializeApp, applicationDefault } = require("firebase-admin/app");
const { getFirestore } = require("firebase-admin/firestore");

const [code, name, url, notes = "", urlArm64 = ""] = process.argv.slice(2);
if (!/^\d+$/.test(code ?? "") || !name || !url?.startsWith("https://")) {
  console.error("Usage: publish-config.mjs <versionCode> <versionName> <https apkUrl> [notes]");
  process.exit(1);
}
initializeApp({ credential: applicationDefault() });
const db = getFirestore();
const ref = db.collection("appConfig").doc("latest");
const prev = (await ref.get()).data();
if (prev && prev.versionCode >= Number(code)) {
  console.error(`Refusing to publish: live versionCode ${prev.versionCode} >= ${code}.`);
  process.exit(1);
}
await ref.set({
  versionCode: Number(code), versionName: name, apkUrl: url, notes, publishedAt: Date.now(),
  ...(urlArm64.startsWith("https://") ? { apkUrlArm64: urlArm64 } : {}),
});
console.log(`appConfig/latest -> ${name} (${code})`);
