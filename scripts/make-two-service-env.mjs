import { randomBytes } from "node:crypto";
import { execFileSync } from "node:child_process";
import { existsSync } from "node:fs";
import { chmod, writeFile } from "node:fs/promises";
import { resolve } from "node:path";

const destination = process.argv[2];
if (!destination || existsSync(destination)) throw new Error("Provide a new private environment file path.");
const keyFile = resolve(`${destination}.p12`);
if (existsSync(keyFile)) throw new Error("Signing key path already exists.");
const secret = () => randomBytes(32).toString("hex");
const keyPassword = secret();
const frontendPort = process.env.HEALTHBRIDGE_FRONTEND_PORT || "5173";
const issuer = `http://127.0.0.1:${frontendPort}`;
execFileSync("keytool", ["-genkeypair", "-alias", "healthbridge-identity-1", "-keyalg", "RSA", "-keysize", "2048",
  "-validity", "365", "-dname", "CN=HealthBridge local preview", "-storetype", "PKCS12", "-keystore", keyFile,
  "-storepass:env", "HB_PREVIEW_KEY_PASSWORD", "-keypass:env", "HB_PREVIEW_KEY_PASSWORD"],
  {env:{...process.env, HB_PREVIEW_KEY_PASSWORD:keyPassword}, stdio:"ignore"});
if (process.platform !== "win32") await chmod(keyFile,0o600);
const env = {
  POSTGRES_PASSWORD:secret(), HEALTHBRIDGE_AUTH_DB_PASSWORD:secret(), HEALTHBRIDGE_MYSQL_ROOT_PASSWORD:secret(),
  HEALTHBRIDGE_OAUTH_ISSUER:issuer, HEALTHBRIDGE_OAUTH_REDIRECT_URI:`${issuer}/login/oauth2/code/healthbridge`,
  HEALTHBRIDGE_FRONTEND_PORT:frontendPort, HEALTHBRIDGE_OAUTH_CLIENT_SECRET:secret(),
  HEALTHBRIDGE_OAUTH_KEYSTORE_PASSWORD:keyPassword, HEALTHBRIDGE_OAUTH_KEYSTORE_HOST:keyFile.replaceAll("\\","/"),
  HEALTHBRIDGE_CORE_INTROSPECTION_SECRET:secret(), HEALTHBRIDGE_SECURE_COOKIES:"false",
  HEALTHBRIDGE_ADMIN_EMAIL:"split-preview@example.test", HEALTHBRIDGE_ADMIN_PASSWORD:secret(),
  HEALTHBRIDGE_INSURANCE_POLICY_KEY:secret(), REDIS_PASSWORD:secret(), RABBITMQ_USERNAME:"healthbridge", RABBITMQ_PASSWORD:secret(),
  MINIO_ROOT_USER:"preview-storage-admin", MINIO_ROOT_PASSWORD:secret(), MINIO_ACCESS_KEY:"preview-storage-app", MINIO_SECRET_KEY:secret(),
};
await writeFile(destination,Object.entries(env).map(([key,value])=>`${key}=${value}`).join("\n")+"\n",{flag:"wx",mode:0o600});
