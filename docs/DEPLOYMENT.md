# LAN / Wi-Fi deployment

CamLink is designed to run like DroidCam or IP Webcam: a small signaling
server on your computer, the phone and OBS on the same Wi-Fi/LAN. **No domain,
DNS record, TLS certificate or cloud account is required.**

```
Phone (native app) ── Wi-Fi ──▶ computer:8787 ──▶ OBS Browser Source
        └──────────── WebRTC media over LAN ─────────────┘
```

## 1. Run the server

```bash
cp .env.example .env
# Set GRANT_SECRET to a random value before using Docker/production mode.
npm install
npm run build
npm start
```

The server listens on `0.0.0.0:8787`. On startup it logs the Wi-Fi/LAN URLs it
detected, for example:

```json
{
  "msg": "CamLink signaling server listening",
  "port": 8787,
  "studio": "http://localhost:8787/studio/",
  "lanUrls": ["http://192.168.1.20:8787"]
}
```

Open the studio from the computer at <http://localhost:8787/studio/>. Open
`http://<lan-ip>:8787/studio/` from another device on the same network.

Find the LAN IPv4 address if needed:

- Linux: `hostname -I`
- macOS: `ipconfig getifaddr en0`
- Windows: `ipconfig` → IPv4 Address

## 2. Start the camera

- **Native Android/iOS app:** set the server URL to
  `http://<computer-lan-ip>:8787`, e.g. `http://192.168.1.20:8787`, then go live.
- **Browser studio on the computer:** open `http://localhost:8787/studio/` and tap
  Go live.
- Browser camera APIs require HTTPS or `localhost`, so a phone browser opening
  `http://192.168.1.20:8787` cannot access the camera. That is why the native
  app is the phone client. The receiver itself works over LAN HTTP in OBS.

## 3. Connect OBS

1. Copy the Browser Source URL from **Connect**.
2. In OBS: **Sources → + → Browser**.
3. Paste the URL, set width `1920`, height `1080`.
4. Uncheck “Shutdown source when not visible”.
5. Leave audio enabled if the microphone is enabled.

The viewer URL uses the LAN IP you used to open the studio. If you open the
studio via `localhost`, the copied URL is a loopback URL that only works on that
computer. To share with a receiver on the same Wi-Fi, open the studio via the
computer's LAN IP before copying the link. Alternatively set:

```dotenv
PUBLIC_BASE_URL=http://192.168.1.20:8787
```

## Docker (LAN only)

```bash
cp .env.example .env
# set GRANT_SECRET
docker compose up -d --build
```

The container publishes **8787** directly on the host. There is no Caddy/DNS
step. Open:

```text
http://<computer-lan-ip>:8787/studio/
```

Set `PUBLIC_BASE_URL=http://<computer-lan-ip>:8787` if the container needs to
emit links for other devices rather than using the request origin.

## Firewall

Allow TCP **8787** on the local network only. The phone must reach the server
on that port; WebRTC media uses ephemeral UDP/TCP candidates negotiated by ICE.

- Linux UFW: `sudo ufw allow from 192.168.1.0/24 to any port 8787 proto tcp`
- Windows: allow the Node/Docker process on **Private** networks only.
- Do not forward 8787 from your router to the internet.

## Same Wi-Fi troubleshooting

1. Confirm the phone can open `http://<lan-ip>:8787/api/health` in its browser.
2. Check that the network is **Private/Home**, not a guest network with client
   isolation.
3. If the viewer count stays at 0, check the browser console / OBS CEF and the
   connection diagnostics.
4. On networks that block device-to-device traffic, either disable client
   isolation or run an optional TURN relay on the LAN.

## Optional TURN relay (advanced)

Direct peer-to-peer WebRTC normally works on a home/office Wi-Fi. TURN is only
needed when the router isolates clients or blocks direct UDP paths. It still
runs entirely on your LAN—no public domain is required.

```bash
docker run --rm --name camlink-turn \
  -p 3478:3478/tcp -p 3478:3478/udp \
  -p 49160-49200:49160-49200/udp \
  coturn/coturn:4.6-alpine \
  -n --lt-cred-mech --use-auth-secret \
  --static-auth-secret='a-long-local-turn-secret' \
  --realm=camlink --external-ip='192.168.1.20' \
  --min-port=49160 --max-port=49200 --fingerprint --no-cli
```

Then set in `.env`:

```dotenv
TURN_URLS=turn:192.168.1.20:3478?transport=udp
TURN_SECRET=a-long-local-turn-secret
```

Restart the app. `/api/health` reports `turnConfigured: true`.

## Security on a LAN

- Set a strong `GRANT_SECRET`; Docker/production refuses the placeholder.
- A viewer URL is a bearer credential. Rotate/revoke from the app when done.
- Do not expose the server to the public internet. If remote access is needed,
  use a VPN (Tailscale/WireGuard) or a properly secured HTTPS reverse proxy.
- Back up `/data/camlink.sqlite` (or the bind-mounted equivalent) while the
  server is stopped. Only hashed session metadata is stored; no media.
- Captured photos are written/downloaded to the phone or computer. Nothing is
  uploaded to a cloud service.

## Native builds

Android and iOS source are in [`android/`](../android/README.md) and
[`ios/`](../ios/README.md). They require a physical device and, for NDI/HDMI,
the hardware/SDK checks described in
[`docs/PLATFORM_LIMITATIONS.md`](PLATFORM_LIMITATIONS.md).
