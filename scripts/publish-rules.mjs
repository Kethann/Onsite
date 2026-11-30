// Publishes firebase/firestore.rules using the Admin SDK (needs only the Firebase Rules role,
// unlike `firebase deploy`, which also needs Service Usage permission).
// Auth: GOOGLE_APPLICATION_CREDENTIALS must point at a Firebase service-account JSON.
import { createRequire } from "node:module";
import { readFileSync } from "node:fs";
const require = createRequire(import.meta.url);
const { initializeApp, applicationDefault } = require("firebase-admin/app");
const { getSecurityRules } = require("firebase-admin/security-rules");

initializeApp({ credential: applicationDefault() });
const source = readFileSync(new URL("../firebase/firestore.rules", import.meta.url), "utf8");
await getSecurityRules().releaseFirestoreRulesetFromSource(source);
console.log("Firestore rules published.");
