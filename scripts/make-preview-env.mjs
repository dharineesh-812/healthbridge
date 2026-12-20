import { randomBytes } from "node:crypto";
import { writeFile } from "node:fs/promises";

const path = process.argv[2];
if (!path) throw new Error("Provide a new, ignored environment file path for isolated preview credentials.");
const secret = () => randomBytes(32).toString("hex");
const env = {
  HEALTHBRIDGE_PUBLIC_URL: "https://localhost",
  HEALTHBRIDGE_RELEASE_PROFILES: "production,portfolio",
  POSTGRES_PASSWORD: secret(), REDIS_PASSWORD: secret(), RABBITMQ_PASSWORD: secret(),
  MINIO_ROOT_USER: "preview-storage-admin", MINIO_ROOT_PASSWORD: secret(),
  MINIO_ACCESS_KEY: "preview-storage-app", MINIO_SECRET_KEY: secret(),
  HEALTHBRIDGE_JWT_SECRET: randomBytes(48).toString("base64"),
  HEALTHBRIDGE_INSURANCE_POLICY_KEY: randomBytes(32).toString("base64"),
  HEALTHBRIDGE_ADMIN_EMAIL: "release-preview@example.test", HEALTHBRIDGE_ADMIN_PASSWORD: secret(),
};
const contents = Object.entries(env).map(([key, value]) => `${key}=${value}`).join("\n") + "\n";
await writeFile(path, contents, {flag: "wx", mode: 0o600});
