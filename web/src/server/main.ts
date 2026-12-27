/** Starts the relay from environment variables. See web/README.md. */
import { createRelay } from "./relay.js";

const port = Number(process.env.PORT ?? 8080);
const hostKey = process.env.RELAY_HOST_KEY ?? "";
const version = process.env.BUILD_VERSION ?? "dev";
const allowedOrigins = (process.env.ALLOWED_ORIGINS ?? "").split(",").map((s) => s.trim()).filter(Boolean);

let relay;
try {
  relay = createRelay({ hostKey, version, allowedOrigins });
} catch (e) {
  console.error((e as Error).message);
  process.exit(1);
}

relay.server.listen(port, () => {
  console.log(`DND Compendium relay ${version} listening on port ${port}`);
});

const stop = () => {
  console.log("Shutting down");
  void relay.close().then(() => process.exit(0));
};
process.on("SIGTERM", stop);
process.on("SIGINT", stop);
