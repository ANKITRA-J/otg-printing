import { createHash, createHmac, timingSafeEqual } from "node:crypto"
import type { Config, Context } from "@netlify/functions"

export const config: Config = {
  path: "/api/*",
}

const MAX_PROXY_BYTES = 5_500_000
const SESSION_COOKIE_NAME = "shrike_portal"
const SESSION_TTL_SECONDS = 7 * 24 * 60 * 60

function getRelayConfig(): { url: string; token: string } | null {
  const rawUrl = Netlify.env.get("RELAY_URL")?.trim() ?? ""
  const token = Netlify.env.get("RELAY_API_TOKEN")?.trim() ?? ""
  const url = rawUrl.replace(/\/+$/, "")
  if (!url || !token) return null
  return { url, token }
}

function getAuthSecrets(): { portalPassword: string; cookieSecret: string } | null {
  const portalPassword = Netlify.env.get("PORTAL_PASSWORD")?.trim() ?? ""
  const cookieSecret =
    Netlify.env.get("PORTAL_COOKIE_SECRET")?.trim() ||
    Netlify.env.get("RELAY_API_TOKEN")?.trim() ||
    ""
  if (!portalPassword || !cookieSecret) return null
  return { portalPassword, cookieSecret }
}

function sha256Digest(value: string): Buffer {
  return createHash("sha256").update(value, "utf8").digest()
}

function constantTimeMatch(a: string, b: string): boolean {
  return timingSafeEqual(sha256Digest(a), sha256Digest(b))
}

function signSessionToken(secret: string): string {
  const exp = Math.floor(Date.now() / 1000) + SESSION_TTL_SECONDS
  const payload = `v1.${exp}`
  const sig = createHmac("sha256", secret).update(payload, "utf8").digest("base64url")
  return `${payload}.${sig}`
}

function verifySessionCookie(req: Request, secret: string): boolean {
  const rawCookie = req.headers.get("cookie") ?? ""
  if (!rawCookie) return false
  let token = ""
  for (const part of rawCookie.split(";")) {
    const trimmed = part.trim()
    if (trimmed.startsWith(`${SESSION_COOKIE_NAME}=`)) {
      token = trimmed.slice(SESSION_COOKIE_NAME.length + 1)
      break
    }
  }
  const segments = token.split(".")
  if (segments.length !== 3 || segments[0] !== "v1") return false
  const [ver, expStr, providedSig] = segments
  const exp = Number(expStr)
  if (!Number.isFinite(exp) || exp < Math.floor(Date.now() / 1000)) {
    return false
  }
  const expectedSig = createHmac("sha256", secret)
    .update(`${ver}.${expStr}`, "utf8")
    .digest("base64url")
  return constantTimeMatch(providedSig, expectedSig)
}

function buildSessionCookieHeader(req: Request, token: string, maxAgeSeconds: number): string {
  const isHttps = new URL(req.url).protocol === "https:"
  const parts = [
    `${SESSION_COOKIE_NAME}=${token}`,
    "Path=/",
    "HttpOnly",
    "SameSite=Lax",
    `Max-Age=${maxAgeSeconds}`,
  ]
  if (isHttps) parts.push("Secure")
  return parts.join("; ")
}

async function forwardJsonRelay(
  relay: { url: string; token: string },
  path: string,
  method: "GET" | "POST",
  body?: string,
): Promise<Response> {
  const headers: Record<string, string> = {
    Authorization: `Bearer ${relay.token}`,
    Accept: "application/json",
  }
  if (body !== undefined) {
    headers["Content-Type"] = "application/json"
  }
  const upstream = await fetch(`${relay.url}${path}`, {
    method,
    headers,
    body,
    signal: AbortSignal.timeout(15_000),
  })
  const text = await upstream.text()
  return new Response(text, {
    status: upstream.status,
    headers: {
      "content-type": upstream.headers.get("content-type") ?? "application/json",
      "cache-control": "no-store",
    },
  })
}

export default async (req: Request, _context: Context): Promise<Response> => {
  const url = new URL(req.url)
  const pathname = url.pathname
  const authSecrets = getAuthSecrets()

  if (!authSecrets) {
    return Response.json(
      { detail: "Portal password is not configured on Netlify (missing PORTAL_PASSWORD)" },
      { status: 503, headers: { "cache-control": "no-store" } },
    )
  }

  if (req.method === "POST" && pathname === "/api/login") {
    let submitted = ""
    try {
      const body = (await req.json()) as { password?: unknown }
      if (typeof body?.password === "string") {
        submitted = body.password
      }
    } catch {
      return Response.json(
        { detail: "Invalid JSON request" },
        { status: 400, headers: { "cache-control": "no-store" } },
      )
    }

    if (!submitted || !constantTimeMatch(submitted, authSecrets.portalPassword)) {
      await new Promise((r) => setTimeout(r, 180))
      return Response.json(
        { detail: "Incorrect password" },
        { status: 401, headers: { "cache-control": "no-store" } },
      )
    }

    const token = signSessionToken(authSecrets.cookieSecret)
    return Response.json(
      { ok: true },
      {
        headers: {
          "set-cookie": buildSessionCookieHeader(req, token, SESSION_TTL_SECONDS),
          "cache-control": "no-store",
        },
      },
    )
  }

  if (req.method === "POST" && pathname === "/api/logout") {
    return Response.json(
      { ok: true },
      {
        headers: {
          "set-cookie": buildSessionCookieHeader(req, "", 0),
          "cache-control": "no-store",
        },
      },
    )
  }

  if (!verifySessionCookie(req, authSecrets.cookieSecret)) {
    return Response.json(
      { detail: "Sign in required" },
      { status: 401, headers: { "cache-control": "no-store" } },
    )
  }

  const relay = getRelayConfig()
  if (!relay) {
    return Response.json(
      { detail: "Relay is not configured on Netlify (missing RELAY_URL or RELAY_API_TOKEN)" },
      { status: 503, headers: { "cache-control": "no-store" } },
    )
  }

  try {
    if (req.method === "GET" && pathname === "/api/status") {
      return await forwardJsonRelay(relay, `/api/status${url.search}`, "GET")
    }

    if (req.method === "POST" && pathname === "/api/printer/reset") {
      return await forwardJsonRelay(relay, "/api/printer/reset", "POST")
    }

    if (req.method === "POST" && pathname === "/api/printer/nozzle-check") {
      return await forwardJsonRelay(relay, "/api/printer/nozzle-check", "POST")
    }

    if (req.method === "POST" && pathname === "/api/jobs/clear") {
      return await forwardJsonRelay(relay, "/api/jobs/clear", "POST")
    }

    if (req.method === "POST" && pathname === "/api/print/cached") {
      const jsonBody = await req.text()
      return await forwardJsonRelay(relay, "/api/print/cached", "POST", jsonBody)
    }

    const cancelMatch = /^\/api\/jobs\/([A-Za-z0-9_-]+)\/cancel$/.exec(pathname)
    if (req.method === "POST" && cancelMatch) {
      return await forwardJsonRelay(
        relay,
        `/api/jobs/${encodeURIComponent(cancelMatch[1])}/cancel`,
        "POST",
      )
    }

    if (req.method === "POST" && pathname === "/api/upload-ticket") {
      const upstream = await fetch(`${relay.url}/api/upload-ticket`, {
        method: "POST",
        headers: {
          Authorization: `Bearer ${relay.token}`,
          Accept: "application/json",
        },
        signal: AbortSignal.timeout(15_000),
      })
      const data = (await upstream.json().catch(() => ({}))) as Record<string, unknown>
      if (!upstream.ok) {
        return Response.json(data, {
          status: upstream.status,
          headers: { "cache-control": "no-store" },
        })
      }
      const ticket = String(data.ticket ?? "")
      return Response.json(
        {
          ...data,
          direct_print_url: `${relay.url}/api/print?ticket=${encodeURIComponent(ticket)}`,
        },
        { headers: { "cache-control": "no-store" } },
      )
    }

    if (req.method === "POST" && pathname === "/api/print") {
      const contentLength = Number(req.headers.get("content-length") ?? "0")
      if (contentLength > MAX_PROXY_BYTES) {
        return Response.json(
          { detail: "File exceeds Netlify proxy limit; use direct ticket upload." },
          { status: 413, headers: { "cache-control": "no-store" } },
        )
      }
      const contentType = req.headers.get("content-type") ?? ""
      if (!contentType.includes("multipart/form-data")) {
        return Response.json(
          { detail: "Expected multipart/form-data upload" },
          { status: 400, headers: { "cache-control": "no-store" } },
        )
      }
      const bodyBytes = await req.arrayBuffer()
      if (bodyBytes.byteLength > MAX_PROXY_BYTES) {
        return Response.json(
          { detail: "File exceeds Netlify proxy limit; use direct ticket upload." },
          { status: 413, headers: { "cache-control": "no-store" } },
        )
      }
      const upstream = await fetch(`${relay.url}/api/print`, {
        method: "POST",
        headers: {
          Authorization: `Bearer ${relay.token}`,
          "Content-Type": contentType,
        },
        body: bodyBytes,
        signal: AbortSignal.timeout(25_000),
      })
      const text = await upstream.text()
      return new Response(text, {
        status: upstream.status,
        headers: {
          "content-type": upstream.headers.get("content-type") ?? "application/json",
          "cache-control": "no-store",
        },
      })
    }

    return Response.json(
      { detail: "Not found" },
      { status: 404, headers: { "cache-control": "no-store" } },
    )
  } catch (err) {
    const message = err instanceof Error ? err.message : "Relay communication failed"
    return Response.json(
      { detail: `Cloud relay unreachable: ${message}` },
      { status: 502, headers: { "cache-control": "no-store" } },
    )
  }
}
