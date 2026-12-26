# Make the panel reachable from outside

Open the panel and your public pages through a domain, with HTTPS. This is needed when you or your players are not on the same network as the server. The usual way is a reverse proxy (nginx, Caddy, Cloudflare) that handles HTTPS and forwards to Dash. Never open the panel port to the whole internet without HTTPS.

## Steps

1. **Choose the panel port.** The panel listens on `port` in `config.yml` (`8080` unless you changed it; also shown as *Web port* on the page **Plugin Settings**, tab **Connection**). Open it only on the proxy machine, not to everybody. Changing the port needs a server restart.
2. **Put a reverse proxy in front.** Point your domain at nginx or Caddy and forward to the panel port. Forward `Host` and `X-Forwarded-Proto` so Dash sees the address your browser uses. Examples are below.
3. **Tell Dash the browser address of the panel.** Type it as *Panel URL* on the page **Plugin Settings**, tab **Connection** (for example `https://panel.example.com`, key `panel-url`). Dash uses it in setup links and for single sign-on.
4. **Trust your proxy for visitor addresses.** Behind a proxy that is not on the same machine, list its address in `proxy.trusted-proxies` in `config.yml`, so the panel sees the real address of each visitor (logins, limits and the IP allow-list depend on it). A proxy on the same machine, or on a private network, is trusted already with the default `proxy.client-ip: auto`.
5. **Limit the panel to your own addresses.** The page **IP allow-list** lets only your own addresses sign in. Preview and check it before you save so you do not lock yourself out.

Public pages (status, whitelist, appeals, tickets) can be given their own port with `public-site.enabled`, see [Let players apply for the whitelist](whitelist-applications.md). Then you proxy that port (default `8081`) for your players and keep the panel port private.

**ForgeDash and FabricDash:** the page is called **Mod Settings** instead of **Plugin Settings**, and `config.yml` lives in `config/forgedash/` or `config/fabricdash/`.

## Example: nginx, panel on its own domain

```nginx
server {
    listen 443 ssl http2;
    server_name panel.example.com;

    ssl_certificate     /etc/letsencrypt/live/panel.example.com/fullchain.pem;
    ssl_certificate_key /etc/letsencrypt/live/panel.example.com/privkey.pem;

    location / {
        proxy_pass http://127.0.0.1:8080;
        proxy_set_header Host $host;
        proxy_set_header X-Forwarded-Proto $scheme;
        proxy_set_header X-Forwarded-For $remote_addr;
    }
}
```

The panel only uses plain HTTP requests; no WebSocket upgrade headers are needed.

## Example: nginx, panel below a sub-path

To serve the panel at `https://example.org/admin/`, set `base-path: "/admin"` in `config.yml` and strip the prefix in the proxy. The trailing slash on `proxy_pass` does that:

```nginx
location /admin/ {
    proxy_pass http://127.0.0.1:8080/;
    proxy_set_header Host $host;
    proxy_set_header X-Forwarded-Proto $scheme;
    proxy_set_header X-Forwarded-For $remote_addr;
}
```

When `base-path` is left blank, an `X-Forwarded-Prefix` header sent by the proxy is honoured instead. Traefik users use the `StripPrefix` middleware.

## Example: Caddy

```caddyfile
panel.example.com {
    reverse_proxy 127.0.0.1:8080
}
```

Caddy gets the certificate by itself and forwards `Host` and `X-Forwarded-Proto` by default. For a sub-path with `base-path: "/admin"`:

```caddyfile
example.org {
    handle_path /admin/* {
        reverse_proxy 127.0.0.1:8080
    }
}
```

`handle_path` strips the prefix before forwarding.

## It does not work

- **The panel page loads without styles or buttons do nothing.** The proxy does not forward the right headers, or the panel is served below a sub-path. Set `base-path` in `config.yml` (for example `/admin`) and let the proxy strip that prefix.
- **Sign-in loops or says the request is not same-origin.** The proxy must forward `Host` (or `X-Forwarded-Host`) and `X-Forwarded-Proto`, so the address Dash sees is the one in the browser.
- **Logs show the proxy address for every visitor.** Add the proxy to `proxy.trusted-proxies` in `config.yml`, or keep the proxy on the same machine.
