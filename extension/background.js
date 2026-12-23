// « Ranger dans Nutkin » au clic droit, sur un lien ou sur la page.
if (typeof importScripts === "function") importScripts("config.js", "common.js");
const N = globalThis.Nutkin;

N.api.runtime.onInstalled.addListener(({ reason }) => {
  N.api.contextMenus.create({ id: "nutkin", title: N.tr("Ranger dans Nutkin", "Save to Nutkin"), contexts: ["page", "link", "video"] });
  // dès l'installation : la bibliothèque s'ouvre et propose de connecter Google Drive
  if (reason === "install") N.api.tabs.create({ url: N.api.runtime.getURL("library.html") });
});

async function badge(text, color, title) {
  await N.api.action.setBadgeBackgroundColor({ color });
  await N.api.action.setBadgeText({ text });
  await N.api.action.setTitle({ title });
  setTimeout(() => { N.api.action.setBadgeText({ text: "" }); N.api.action.setTitle({ title: "Nutkin" }); }, 4000);
}

N.api.contextMenus.onClicked.addListener(async (info, tab) => {
  try {
    if (!(await N.connected())) return void N.api.tabs.create({ url: N.api.runtime.getURL("library.html") });
    const link = info.linkUrl || info.pageUrl || tab?.url;
    await N.save({ url: link, title: info.linkUrl ? (info.selectionText || "") : (tab?.title || "") });
    await badge("✓", "#2f9e44", N.tr("Rangé dans Nutkin", "Saved to Nutkin"));
  } catch (e) {
    await badge("!", "#e03131", e.message);
  }
});
