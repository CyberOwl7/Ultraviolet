// Serves ONE APK file on the local network so the phone can download and install it (no debugging needed).
// Usage: node serve-apk.js <path-to-apk>      Stops by itself after the download, or after 10 minutes, or on Ctrl+C.
const http = require("http");
const fs = require("fs");
const os = require("os");
const path = require("path");

const apk = process.argv[2];
if (!apk || !fs.existsSync(apk)) { console.error("APK not found: " + apk); process.exit(1); }
const PORT = 8080;
const NAME = "Ultraviolet.apk";

function lanAddresses() {
  const out = [];
  for (const list of Object.values(os.networkInterfaces())) {
    for (const a of list || []) {
      if (a.family === "IPv4" && !a.internal && !a.address.startsWith("169.254.")) out.push(a.address);
    }
  }
  const isHome = (ip) => /^(192\.168\.|10\.|172\.(1[6-9]|2\d|3[01])\.)/.test(ip);
  return out.sort((x, y) => Number(isHome(y)) - Number(isHome(x)));
}

const server = http.createServer((req, res) => {
  if (req.url.split("?")[0] !== "/" + NAME) {
    res.writeHead(302, { Location: "/" + NAME });
    return res.end();
  }
  const size = fs.statSync(apk).size;
  res.writeHead(200, {
    "Content-Type": "application/vnd.android.package-archive",
    "Content-Length": size,
    "Content-Disposition": 'attachment; filename="' + NAME + '"',
  });
  fs.createReadStream(apk).pipe(res);
  res.on("finish", () => {
    console.log("\nPhone downloaded the APK. Open the downloaded file / notification on the phone and tap Install.");
    setTimeout(() => process.exit(0), 3000);
  });
});

server.on("error", (e) => {
  console.error(e.code === "EADDRINUSE" ? "Port " + PORT + " is already in use. Close the other window and retry." : String(e));
  process.exit(1);
});

server.listen(PORT, "0.0.0.0", () => {
  const ips = lanAddresses();
  console.log("Serving " + path.basename(apk) + " (" + (fs.statSync(apk).size / 1048576).toFixed(1) + " MB)");
  console.log("\nOn the phone (same Wi-Fi as this PC) open this link in the browser:\n");
  if (ips.length === 0) console.log("  No network address found. Is the PC on Wi-Fi/LAN?");
  for (const ip of ips) console.log("  http://" + ip + ":" + PORT + "/" + NAME);
  console.log("\nIf Windows asks about the firewall, allow Node.js on PRIVATE networks.");
  console.log("First time only: Android asks to allow your browser to install apps; allow it.");
  console.log("Waiting for the phone... (Ctrl+C to cancel; stops by itself after 10 minutes)");
  setTimeout(() => { console.log("\nTimed out, server stopped."); process.exit(0); }, 10 * 60 * 1000);
});
