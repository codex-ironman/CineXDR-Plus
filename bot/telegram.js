/**
 * StreamLah Assistant in Telegram: /install (a device menu; a device swaps in its steps and download
 * buttons), /help, and a welcome for whoever joins the StreamLah group. In English.
 * Updates reach /telegram with the secret given to setWebhook (derived from the bot token).
 */
export const REPO = "Latrixz/streamlah";
export const PAGE = `https://github.com/${REPO}`;
export const GUIDE = `${PAGE}/blob/main/INSTALL.md`;
export const SHORT = "streamlah-assistant.airroom.workers.dev";
const CHAT = "streamlah";
const ISSUES = `${PAGE}/issues/new`;

export const esc = (s) => String(s).replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;");
// English only: one language for StreamLah's group. (Each text keeps a zh part, unused.)
const both = (en) => en.join("\n");

/** Which file each device takes, by what the release script names them. */
export const FILES = {
  android: /android-arm64-v8a.*\.apk$/,
  tv: /android-armeabi-v7a.*\.apk$/,
  mac: /macos.*\.dmg$/,
  windows: /windows.*setup.*\.exe$/,
  windowsZip: /windows.*\.zip$/,
  linux: /linux-x64.*\.AppImage$/,
  linuxArm: /linux-arm64.*\.AppImage$/,
  flatpak: /linux-x64.*\.flatpak$/,
  flatpakArm: /linux-arm64.*\.flatpak$/,
  iphone: /ios.*\.ipa$/,
};
export const DEVICES = [
  ["android", "📱 Android phone / tablet"],
  ["tv", "📺 Android TV / Google TV / TV box"],
  ["iphone", "🍏 iPhone / iPad"],
  ["windows", "🪟 Windows"],
  ["mac", "🍎 Mac"],
  ["linux", "🐧 Linux"],
];

export async function latest() {
  const r = await fetch(`https://api.github.com/repos/${REPO}/releases/latest`, { headers: { "user-agent": "streamlah-assistant", accept: "application/vnd.github+json" } });
  if (r.ok) return r.json();
  // GitHub's API allows few anonymous calls from Cloudflare's shared addresses: the same, from its pages.
  console.log("GitHub API", r.status, "- reading the pages");
  const tag = await latestTag();
  if (!tag) return null;
  const ua = { headers: { "user-agent": "streamlah-assistant" } };
  const [feed, files] = await Promise.all([fetch(`${PAGE}/releases.atom`, ua).then((x) => x.text()).catch(() => ""), fetch(`${PAGE}/releases/expanded_assets/${tag}`, ua).then((x) => x.text()).catch(() => "")]);
  const url = `${PAGE}/releases/tag/${tag}`;
  const un = (x) => x.replace(/&lt;/g, "<").replace(/&gt;/g, ">").replace(/&quot;/g, '"').replace(/&#39;/g, "'").replace(/&amp;/g, "&");
  const entry = feed.split("<entry>").slice(1).find((e) => e.includes(`href="${url}"`)) || "";
  const html = un(/<content[^>]*>([\s\S]*?)<\/content>/.exec(entry)?.[1] || "");
  const list = /<ul>([\s\S]*?)<\/ul>/.exec(html)?.[1] || "";
  const body = "**New**\n" + [...list.matchAll(/<li>([\s\S]*?)<\/li>/g)].map((m) => "- " + un(m[1].replace(/<strong>([\s\S]*?)<\/strong>/g, "**$1**").replace(/<code>([\s\S]*?)<\/code>/g, "`$1`").replace(/<[^>]+>/g, "")).replace(/\s+/g, " ").trim()).join("\n");
  const assets = [...new Set([...files.matchAll(/href="\/[^"]+\/releases\/download\/[^/"]+\/([^"]+)"/g)].map((m) => m[1]))]
    .map((name) => ({ name: decodeURIComponent(name), browser_download_url: `${PAGE}/releases/download/${tag}/${name}` }));
  return { tag_name: decodeURIComponent(tag), html_url: url, body, assets };
}
export const fileOf = (rel, re) => rel?.assets?.find((a) => re.test(a.name))?.browser_download_url;

/** The latest release's tag, from where GitHub's own page sends you: no API, so no limit shared with everyone on Cloudflare. */
export async function latestTag() {
  const r = await fetch(`${PAGE}/releases/latest`, { redirect: "manual", headers: { "user-agent": "streamlah-assistant" } });
  return /\/tag\/([^/?#]+)$/.exec(r.headers.get("location") || "")?.[1] || null;
}
/** Each device's file, by the name tools/release.sh gives it. */
const NAMES = {
  android: (v) => `streamlah-android-arm64-v8a-v${v}.apk`,
  tv: (v) => `streamlah-android-armeabi-v7a-v${v}.apk`,
  mac: (v) => `streamlah-macos-arm64-v${v}.dmg`,
  windows: (v) => `streamlah-windows-x64-setup-v${v}.exe`,
  windowsZip: (v) => `streamlah-windows-x64-v${v}.zip`,
  linux: (v) => `streamlah-linux-x64-v${v}.AppImage`,
  linuxArm: (v) => `streamlah-linux-arm64-v${v}.AppImage`,
  flatpak: (v) => `streamlah-linux-x64-v${v}.flatpak`,
  flatpakArm: (v) => `streamlah-linux-arm64-v${v}.flatpak`,
  iphone: (v) => `streamlah-ios-unsigned-v${v}.ipa`,
};
export const linkOf = (tag, key) => (tag ? `${PAGE}/releases/download/${tag}/${NAMES[key](decodeURIComponent(tag).replace(/^v/, ""))}` : `${PAGE}/releases/latest`);

export function menu() {
  return {
    text: both(
      ["📲 <b>Install or update StreamLah</b>", "Android, Android TV, iPhone, Windows, Mac and Linux.", "Which device are you using?"],
      ["📲 <b>安装或更新 StreamLah</b>", "支持安卓、安卓电视、iPhone、Windows、Mac 和 Linux。", "你用的是什么设备？"],
    ),
    keyboard: [...DEVICES.map(([id, label]) => [{ text: label, callback_data: `os:${id}` }]), [{ text: "❓ Help", callback_data: "os:help" }]],
  };
}

export function help() {
  return {
    text: both(
      ["❓ <b>Help</b>", "📲 <b>Install or update:</b> send /install or tap the button below.", "",
        "🔧 <b>Something not working?</b> Report it on GitHub: what you did, what happened, and your device.", "",
        "💡 <b>Quick fixes</b>",
        "• StreamLah tells you when a new version is out, and updates itself on Android, Mac, Windows and Linux (Settings → Version checks now).",
        "• Mac won't open it: System Settings → Privacy &amp; Security → <b>Open Anyway</b>.",
        "• Android won't update: allow installs from StreamLah once, then tap Update now again.",
        "• News is posted here in the group.", "", "☕ Like StreamLah? You can support it with the button below."],
      ["❓ <b>帮助</b>", "📲 <b>安装或更新：</b>发送 /install 或点下方按钮。", "",
        "🔧 <b>遇到问题？</b>请在 GitHub 反馈：你做了什么、发生了什么、用的什么设备。", "",
        "💡 <b>常见问题</b>",
        "• 有新版本时 StreamLah 会提示你，安卓、Mac、Windows 和 Linux 会自动更新（设置 → 版本 可立即检查）。",
        "• Mac 打不开：系统设置 → 隐私与安全性 → <b>仍要打开</b>。",
        "• 安卓无法更新：先允许 StreamLah 安装应用，再点一次「立即更新」。",
        "• 更新消息会发布在本群。", "", "☕ 喜欢 StreamLah？可以点下方按钮支持我们。"],
    ),
    keyboard: [
      [{ text: "📲 How to install", callback_data: "os:menu" }],
      [{ text: "🔧 Report a problem", url: ISSUES }],
      [{ text: "💬 Discord", url: "https://discord.gg/8nm4Y8nuhu" }],
      [{ text: "☕ Support", url: "https://buymeacoffee.com/latrixz" }],
    ],
  };
}

const UPDATE_EN = "🔄 <b>Updating:</b> StreamLah offers each new version by itself.";
const UPDATE_ZH = "🔄 <b>更新：</b>有新版本时 StreamLah 会自动提示。";
const GUIDES = {
  android: (f) => ({
    en: ["📱 <b>Android phone / tablet</b>", "1. Tap the download button below, open the file and tap <b>Install</b>.", "2. If asked, allow \"Install unknown apps\" for your browser (or Telegram).", "",
      UPDATE_EN, "Tap <b>Update now</b>, then <b>Update</b>. The first time, Android asks to allow installs from StreamLah: allow it, go back, and tap Update now once more (Settings → Version)."],
    zh: ["📱 <b>安卓手机 / 平板</b>", "1. 点下方按钮下载，打开文件并点「安装」。", "2. 如有提示，请允许浏览器（或 Telegram）「安装未知应用」。", "",
      UPDATE_ZH, "点「立即更新」，再点「更新」。第一次需要允许 StreamLah 安装应用，返回后再点一次「立即更新」（设置 → 版本）。"],
    buttons: [["⬇️ StreamLah (most phones, arm64)", f(FILES.android)], ["⬇️ Older phones (armeabi-v7a)", f(FILES.tv)]],
  }),
  tv: (f) => ({
    en: ["📺 <b>Android TV / Google TV / TV box</b>", "1. On the TV, install the free <b>Downloader</b> app from the Play Store.", `2. In Downloader, type <code>${SHORT}/tv</code>`, "3. Install it; allow \"Install unknown apps\" for Downloader if asked.", "This 32-bit file works on every TV.", "",
      UPDATE_EN, "Press <b>Update now</b>, then <b>Update</b>. The first time, allow installs from StreamLah, then press Update now again in Settings → Version."],
    zh: ["📺 <b>安卓电视 / Google TV / 电视盒子</b>", "1. 在电视的 Play 商店安装免费的 <b>Downloader</b> 应用。", `2. 在 Downloader 中输入 <code>${SHORT}/tv</code>`, "3. 安装应用；如有提示，请允许 Downloader「安装未知应用」。", "这个 32 位版本所有电视都能用。", "",
      UPDATE_ZH, "按「立即更新」，再按「更新」。第一次需要允许 StreamLah 安装应用，然后在 设置 → 版本 再按一次「立即更新」。"],
    buttons: [["⬇️ StreamLah for TV (armeabi-v7a)", f(FILES.tv)]],
  }),
  iphone: (f) => ({
    en: ["🍏 <b>iPhone / iPad</b>", "StreamLah isn't on the App Store, so it's installed from a computer (\"sideloading\"):",
      "1. Download the StreamLah <b>.ipa</b> below onto your computer.", "2. Install <b>Sideloadly</b> or <b>AltStore</b> (free) on the computer; Windows also needs iTunes.",
      "3. Connect your iPhone by USB, drag the .ipa in, sign in with your Apple ID, press Start.", "4. On the iPhone: Settings → General → VPN &amp; Device Management → your email → <b>Trust</b>.",
      "⏳ With a free Apple ID the app stops opening after <b>7 days</b>: reconnect and press Start again (AltStore refreshes by itself).", "",
      "🔄 <b>Updating:</b> an iPhone can't update StreamLah by itself. When StreamLah says a new version is out, install the new .ipa the same way: your profiles and list stay."],
    zh: ["🍏 <b>iPhone / iPad</b>", "StreamLah 不在 App Store 上架，需要用电脑安装（侧载）：",
      "1. 在电脑上下载下方的 StreamLah <b>.ipa</b> 文件。", "2. 在电脑上安装免费的 <b>Sideloadly</b> 或 <b>AltStore</b>；Windows 电脑还需安装 iTunes。",
      "3. 用 USB 连接 iPhone，把 .ipa 拖进去，登录 Apple ID，点 Start。", "4. 在 iPhone 上：设置 → 通用 → VPN 与设备管理 → 你的邮箱 → <b>信任</b>。",
      "⏳ 免费 Apple ID 签名 <b>7 天</b>后失效，需重新连接并点 Start（AltStore 会自动刷新）。", "",
      "🔄 <b>更新：</b>iPhone 无法自动更新。StreamLah 提示有新版本时，用同样方法安装新的 .ipa，个人资料和片单都会保留。"],
    buttons: [["⬇️ StreamLah (.ipa)", f(FILES.iphone)], ["Sideloadly", "https://sideloadly.io/"], ["AltStore", "https://altstore.io/"]],
  }),
  windows: (f) => ({
    en: ["🪟 <b>Windows</b>", "1. Download the <b>setup .exe</b> below and open it.", "2. Follow the steps; StreamLah is then in your Start menu. No administrator needed.", "3. If Windows SmartScreen appears, click <b>More info → Run anyway</b>.", "",
      UPDATE_EN, "Click <b>Update now</b>: it downloads, closes and opens again on the new version."],
    zh: ["🪟 <b>Windows</b>", "1. 下载下方的 <b>安装程序 .exe</b> 并打开。", "2. 按提示安装，之后可在开始菜单找到 StreamLah，无需管理员权限。", "3. 如出现 SmartScreen 提示，点「<b>更多信息 → 仍要运行</b>」。", "",
      UPDATE_ZH, "点「立即更新」：下载后会自动关闭，再以新版本打开。"],
    buttons: [["⬇️ StreamLah for Windows (setup)", f(FILES.windows) || f(FILES.windowsZip)], ...(f(FILES.windows) && f(FILES.windowsZip) ? [["📦 Without installing (.zip)", f(FILES.windowsZip)]] : [])],
  }),
  mac: (f) => ({
    en: ["🍎 <b>Mac</b> (Apple chip: M1 or newer)", "1. Download the .dmg below and open it.", "2. Drag <b>StreamLah</b> to Applications.", "3. If macOS says it can't be opened, open Terminal and run:",
      "<code>xattr -cr /Applications/StreamLah.app</code>", "then open it again (one time). Or: System Settings → Privacy &amp; Security → <b>Open Anyway</b>.", "",
      UPDATE_EN, "Click <b>Update now</b>: it downloads, closes and opens again on the new version. Keep it in Applications."],
    zh: ["🍎 <b>Mac</b>（Apple 芯片：M1 或更新）", "1. 下载下方的 .dmg 并打开。", "2. 把 <b>StreamLah</b> 拖到「应用程序」。", "3. 如果提示无法打开，请打开「终端」运行：",
      "<code>xattr -cr /Applications/StreamLah.app</code>", "然后再打开（只需一次）。或：系统设置 → 隐私与安全性 → <b>仍要打开</b>。", "",
      UPDATE_ZH, "点「立即更新」：下载后会自动关闭，再以新版本打开。请把它放在「应用程序」中。"],
    buttons: [["⬇️ StreamLah for Mac (.dmg)", f(FILES.mac)]],
  }),
  linux: (f) => ({
    en: ["🐧 <b>Linux</b> (Ubuntu 22.04+, Mint 21+, Debian 12, Fedora, Arch…)", "1. Download the <b>AppImage</b> below (x64 for almost every PC; arm64 only for ARM computers).",
      "2. Allow it to run: right-click → Properties → Permissions → <b>Allow executing file as program</b>, or <code>chmod +x streamlah-linux-*.AppImage</code>",
      "3. Open it. StreamLah adds itself to your apps menu.", "If it doesn't open: <code>sudo apt install fuse3</code> (or <code>sudo dnf install fuse3</code>).", "",
      UPDATE_EN, "Click <b>Update now</b>: it downloads, replaces the AppImage and opens again on the new version.", "",
      "Prefer <b>Flatpak</b>? Download the .flatpak below and open it, or <code>flatpak install --user streamlah-linux-*.flatpak</code>. To update, install the new .flatpak the same way."],
    zh: ["🐧 <b>Linux</b>（Ubuntu 22.04+、Mint 21+、Debian 12、Fedora、Arch 等）", "1. 下载下方的 <b>AppImage</b>（大多数电脑选 x64；ARM 电脑选 arm64）。",
      "2. 允许运行：右键 → 属性 → 权限 → <b>允许作为程序执行文件</b>，或运行 <code>chmod +x streamlah-linux-*.AppImage</code>",
      "3. 打开即可，StreamLah 会自动加入应用菜单。", "如果打不开：<code>sudo apt install fuse3</code>（或 <code>sudo dnf install fuse3</code>）。", "",
      UPDATE_ZH, "点「立即更新」：下载后替换 AppImage，并以新版本重新打开。", "",
      "更喜欢 <b>Flatpak</b>？下载下方的 .flatpak 并打开，或运行 <code>flatpak install --user streamlah-linux-*.flatpak</code>。更新时用同样方法安装新的 .flatpak。"],
    buttons: [["⬇️ StreamLah for Linux (x64)", f(FILES.linux)], ...(f(FILES.linuxArm) ? [["⬇️ ARM computers (arm64)", f(FILES.linuxArm)]] : []),
      ...(f(FILES.flatpak) ? [["⬇️ Flatpak (x64)", f(FILES.flatpak)]] : []), ...(f(FILES.flatpakArm) ? [["⬇️ Flatpak (arm64)", f(FILES.flatpakArm)]] : [])],
  }),
};

export async function device(id) {
  const g = GUIDES[id];
  if (!g) return menu();
  const tag = await latestTag();
  const key = Object.fromEntries(Object.entries(FILES).map(([k, re]) => [re.source, k]));
  const { en, zh, buttons } = g((re) => (tag ? linkOf(tag, key[re.source]) : null));
  return {
    text: both(en, zh),
    keyboard: [
      ...buttons.map(([t, u]) => [{ text: t, url: u || `${PAGE}/releases/latest` }]).filter((row, i, all) => i === 0 || row[0].url !== `${PAGE}/releases/latest` || all.length === 1),
      [{ text: "📖 Full guide", url: GUIDE }],
      [{ text: "« Other devices", callback_data: "os:menu" }],
    ],
  };
}

async function api(env, method, params) {
  return fetch(`https://api.telegram.org/bot${env.STREAMLAH_BOT_TOKEN}/${method}`, { method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify(params) })
    .then((r) => r.json()).catch(() => ({ ok: false }));
}
export { api as tg };

/** The secret Telegram sends back with each update; nobody else knows it. */
export async function hookSecret(env) {
  const h = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(`streamlah-webhook:${env.STREAMLAH_BOT_TOKEN || ""}`));
  return [...new Uint8Array(h)].map((b) => b.toString(16).padStart(2, "0")).join("");
}

const ours = (chat) => (chat?.username || "").toLowerCase() === CHAT;

export async function update(env, u) {
  if (u.callback_query) {
    const q = u.callback_query, id = String(q.data || "").replace(/^os:/, "");
    await api(env, "answerCallbackQuery", { callback_query_id: q.id });
    if (!q.message) return;
    const view = id === "menu" ? menu() : id === "help" ? help() : await device(id);
    await api(env, "editMessageText", { chat_id: q.message.chat.id, message_id: q.message.message_id, text: view.text, parse_mode: "HTML", link_preview_options: { is_disabled: true }, reply_markup: { inline_keyboard: view.keyboard } });
    return;
  }
  const cm = u.chat_member;
  if (cm && ours(cm.chat)) {
    const was = cm.old_chat_member?.status, now = cm.new_chat_member?.status, who = cm.new_chat_member?.user;
    if (who && !who.is_bot && ["left", "kicked"].includes(was) && now === "member") await welcome(env, cm.chat.id, who);
    return;
  }
  const m = u.message;
  if (m) {
    if (m.from?.is_bot) return;
    // Someone joined: one welcome at a time, the last one goes.
    if (m.new_chat_members?.length) return;
    const cmd = /^\/(start|install|download|help)(@\w+)?\b/i.exec((m.text || "").trim())?.[1]?.toLowerCase();
    if (m.chat?.type !== "private" && !cmd) return;
    const view = cmd === "help" ? help() : menu();
    await api(env, "sendMessage", { chat_id: m.chat.id, text: view.text, parse_mode: "HTML", reply_markup: { inline_keyboard: view.keyboard },
      ...(m.chat.type !== "private" ? { reply_parameters: { message_id: m.message_id, allow_sending_without_reply: true } } : {}) });
  }
}

async function welcome(env, chatId, user) {
  const name = `<a href="tg://user?id=${user.id}">${esc(user.first_name || user.username || "friend")}</a>`;
  const sent = await api(env, "sendMessage", {
    chat_id: chatId, parse_mode: "HTML", disable_notification: true, link_preview_options: { is_disabled: true },
    text: both(
      [`👋 Welcome ${name} to StreamLah!`, "Tap 📲 below for step-by-step help for your device: Android, Android TV, iPhone, Windows, Mac or Linux.", "Type /install or /help here any time. Feel free to ask questions and chat 💬"],
      [`👋 欢迎 ${name} 加入 StreamLah！`, "点下方 📲 按设备查看安装步骤：安卓、安卓电视、iPhone、Windows、Mac 或 Linux。", "随时在群里发送 /install 或 /help。欢迎提问和聊天 💬"],
    ),
    reply_markup: { inline_keyboard: [[{ text: "📲 How to install", callback_data: "os:menu" }]] },
  });
  if (!sent.ok || !env.STATE) return;
  const prev = await env.STATE.get("welcome");
  if (prev) await api(env, "deleteMessage", { chat_id: chatId, message_id: Number(prev) });
  await env.STATE.put("welcome", String(sent.result.message_id));
}
