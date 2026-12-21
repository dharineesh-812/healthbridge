import { connect } from "node:tls";
import { createHash, X509Certificate } from "node:crypto";

const origin = new URL(process.argv[2]);
if (origin.protocol !== "https:" || !["localhost", "127.0.0.1"].includes(origin.hostname)) {
  throw new Error("A loopback HTTPS origin is required.");
}
const socket = connect({ host: origin.hostname, port: Number(origin.port || 443), servername: origin.hostname });
socket.once("secureConnect", () => {
  const publicKey = new X509Certificate(socket.getPeerCertificate().raw).publicKey.export({ type: "spki", format: "der" });
  process.stdout.write(createHash("sha256").update(publicKey).digest("base64"));
  socket.end();
});
socket.once("error", error => {
  console.error(error.message);
  process.exitCode = 1;
});
