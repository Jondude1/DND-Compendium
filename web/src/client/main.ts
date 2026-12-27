import "./styles.css";
import { App } from "./app.js";
import { h } from "./ui/dom.js";
import { watchForUpdates } from "./update.js";

declare const __BUILD_ID__: string;

const root = document.getElementById("app")!;
new App({ root, hash: location.hash, pageProtocol: location.protocol, storage: localStorage, buildId: __BUILD_ID__ }).start();

window.addEventListener("hashchange", () => location.reload());

watchForUpdates({
  buildId: __BUILD_ID__,
  url: new URL("version.json", location.href.split("#")[0]).toString(),
  onNewVersion: () => {
    if (document.querySelector(".update-bar")) return;
    document.body.prepend(
      h(
        "div",
        { class: "update-bar", role: "status" },
        "A new version is ready.",
        h("button", { type: "button", onclick: () => location.reload() }, "Reload"),
      ),
    );
  },
});
