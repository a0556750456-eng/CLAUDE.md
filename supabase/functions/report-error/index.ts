// report-error — Supabase Edge Function (Deno).
//
// Receives consented, sanitized error reports and opens/updates GitHub issues.
// GitHub credentials remain server-side. JWT is intentionally not required:
// crash reports may be queued while the user is signed out.
//
// Required Edge Function secrets:
//   REPORT_ERROR_PUBLISHABLE_KEY  exact public key used by the app
//   ERROR_REPORT_RATE_LIMIT_SALT  random secret used to hash client IPs
//   GITHUB_TOKEN                  fine-grained token with Issues read/write
//   GITHUB_ERROR_REPO             owner/repository (optional; default below)
//   SUPABASE_URL / SUPABASE_SERVICE_ROLE_KEY are platform-provided.
//
// Before deployment, apply the SQL in
// supabase/reconciliation/20261221_error_report_rate_limits.sql.
// See docs/SUPABASE_MIGRATION_RECONCILIATION_HE.md before applying SQL.

import { createClient } from "jsr:@supabase/supabase-js@2";

const service = createClient(
  Deno.env.get("SUPABASE_URL")!,
  Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!,
);

const REPO = Deno.env.get("GITHUB_ERROR_REPO") ?? "a0556750456-eng/CLAUDE.md";
const MAX_BATCH = 5;
const MAX_BODY_CHARS = 32_000;
const MAX_PER_IP_PER_DAY = 30;
const MAX_PER_FINGERPRINT_PER_DAY = 20;

function json(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json", "Cache-Control": "no-store" },
  });
}

function constantTimeEqual(a: string, b: string): boolean {
  let diff = a.length ^ b.length;
  const length = Math.max(a.length, b.length);
  for (let i = 0; i < length; i++) {
    diff |= (a.charCodeAt(i) || 0) ^ (b.charCodeAt(i) || 0);
  }
  return diff === 0;
}

function sanitize(raw: unknown, max: number): string {
  let value = String(raw ?? "").slice(0, max);
  value = value.replace(
    /(password|passwd|pin|token|secret|api[_-]?key|authorization|bearer)\s*[:=]?\s*\S+/gi,
    "$1=[redacted]",
  );
  value = value.replace(/sb_(publishable|secret)_[A-Za-z0-9_-]+/gi, "[redacted]");
  value = value.replace(/gh[pousr]_[A-Za-z0-9_]{20,}/gi, "[redacted]");
  value = value.replace(/eyJ[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]{10,}/g, "[redacted]");
  value = value.replace(/[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}/g, "[email]");
  value = value.replace(/(?<!\d)(\+?\d[\d\s-]{7,}\d)(?!\d)/g, "[phone]");
  value = value.replace(/-?\d{1,3}\.\d{4,}/g, "[coordinate]");
  value = value.replace(/https?:\/\/([^/\s?#]+)[^\s]*/g, "https://$1/[redacted]");
  value = value.replace(/\/(data|storage|home)\/\S+/g, "/[path]");
  value = value.replace(/[A-Za-z0-9+/=_-]{40,}/g, "[redacted]");
  return value.trim();
}

async function hashClientIp(req: Request): Promise<string | null> {
  const salt = Deno.env.get("ERROR_REPORT_RATE_LIMIT_SALT") ?? "";
  const ip = (
    req.headers.get("cf-connecting-ip") ??
    req.headers.get("x-real-ip") ??
    req.headers.get("x-forwarded-for")?.split(",")[0] ??
    ""
  ).trim();
  // Never store raw IPs. Fail closed if the edge proxy supplies no address.
  if (!salt || !ip || ip.length > 64 || /\s|,/.test(ip)) return null;
  const digest = await crypto.subtle.digest(
    "SHA-256",
    new TextEncoder().encode(salt + "|" + ip),
  );
  return Array.from(new Uint8Array(digest))
    .map((byte) => byte.toString(16).padStart(2, "0"))
    .join("");
}

async function github(path: string, init: RequestInit = {}): Promise<Response> {
  return fetch("https://api.github.com" + path, {
    ...init,
    headers: {
      Authorization: "Bearer " + Deno.env.get("GITHUB_TOKEN"),
      Accept: "application/vnd.github+json",
      "X-GitHub-Api-Version": "2022-11-28",
      "Content-Type": "application/json",
      ...(init.headers ?? {}),
    },
  });
}

Deno.serve(async (req) => {
  if (req.method !== "POST") return json({ error: "method" }, 405);

  const expectedKey = Deno.env.get("REPORT_ERROR_PUBLISHABLE_KEY") ?? "";
  const apiKey = req.headers.get("apikey") ?? "";
  const authorization = req.headers.get("Authorization") ?? "";
  if (
    !expectedKey ||
    !constantTimeEqual(apiKey, expectedKey) ||
    !constantTimeEqual(authorization, "Bearer " + expectedKey)
  ) {
    return json({ error: "unauthorized" }, 401);
  }

  const githubToken = Deno.env.get("GITHUB_TOKEN") ?? "";
  if (!githubToken || !/^[A-Za-z0-9_.-]+\/[A-Za-z0-9_.-]+$/.test(REPO)) {
    return json({ error: "not_configured" }, 503);
  }

  const declaredLength = Number(req.headers.get("content-length") ?? "0");
  if (declaredLength > MAX_BODY_CHARS) return json({ error: "body_too_large" }, 413);

  let body: unknown;
  try {
    const raw = await req.text();
    if (raw.length > MAX_BODY_CHARS) return json({ error: "body_too_large" }, 413);
    body = JSON.parse(raw);
  } catch {
    return json({ error: "invalid_json" }, 400);
  }

  const reports = (body as { reports?: unknown })?.reports;
  if (!Array.isArray(reports) || reports.length === 0 || reports.length > MAX_BATCH) {
    return json({ error: "reports" }, 400);
  }

  const ipHash = await hashClientIp(req);
  if (!ipHash) return json({ error: "rate_limit_unavailable" }, 503);

  const accepted: string[] = [];
  for (const rawReport of reports) {
    if (!rawReport || typeof rawReport !== "object" || Array.isArray(rawReport)) continue;
    const report = rawReport as Record<string, unknown>;
    const fingerprint = String(report.fingerprint ?? "").toLowerCase();
    const id = sanitize(report.id, 64);
    if (!/^[0-9a-f]{16,64}$/.test(fingerprint) || !id) continue;

    // Atomic server-side limits; never fail open if the limiter is unavailable.
    const { data: allowed, error: limitError } = await service.rpc(
      "consume_error_report_rate_limit",
      {
        _ip_hash: ipHash,
        _fingerprint: fingerprint,
        _max_ip_per_day: MAX_PER_IP_PER_DAY,
        _max_fingerprint_per_day: MAX_PER_FINGERPRINT_PER_DAY,
      },
    );
    if (limitError) return json({ error: "rate_limit_unavailable" }, 503);
    if (allowed !== true) {
      // A rate-limited report is acknowledged so the phone does not retry forever.
      accepted.push(id);
      continue;
    }

    const type = sanitize(report.type, 200) || "Error";
    const screen = sanitize(report.screen, 80) || "unknown";
    const action = sanitize(report.action, 80) || "unknown";
    const message = sanitize(report.message, 500);
    const stack = sanitize(report.stack, 6_000);
    const versionName = sanitize(report.versionName, 40);
    const versionCode = Math.max(0, Math.min(2_000_000_000, Math.trunc(Number(report.versionCode) || 0)));
    const androidSdk = Math.max(0, Math.min(1000, Math.trunc(Number(report.androidSdk) || 0)));
    const count = Math.max(1, Math.min(1000, Math.trunc(Number(report.count) || 1)));

    const { data: existing, error: loadError } = await service
      .from("error_reports")
      .select("fingerprint,issue_number,total_count,day_count,day")
      .eq("fingerprint", fingerprint)
      .maybeSingle();
    if (loadError) return json({ error: "report_store_unavailable" }, 503);

    const marker = "<!-- manul-error-fingerprint:" + fingerprint + " -->";
    const bodyText = [
      marker,
      "**Version:** " + versionName + " (" + versionCode + ") · **Android SDK:** " + androidSdk,
      "**Screen:** " + screen + " · **Action:** " + action + " · **Count:** " + count,
      "",
      "**Type:** " + type,
      message ? "**Message:** " + message : "",
      stack ? "\n<pre>\n" + stack + "\n</pre>" : "",
      "",
      "_Automatic sanitized report from the Manul app (user consent on)._",
    ].filter(Boolean).join("\n");

    let issueNumber: number | null = existing?.issue_number ?? null;
    if (issueNumber) {
      const comment = await github(
        "/repos/" + REPO + "/issues/" + issueNumber + "/comments",
        { method: "POST", body: JSON.stringify({ body: bodyText }) },
      );
      if (!comment.ok) return json({ error: "github_comment" }, 502);
    } else {
      const created = await github("/repos/" + REPO + "/issues", {
        method: "POST",
        body: JSON.stringify({
          title: "[error] " + type + " · " + screen + "/" + action + " · " + versionName,
          body: bodyText,
          labels: ["error-report"],
        }),
      });
      if (!created.ok) return json({ error: "github_create" }, 502);
      issueNumber = (await created.json())?.number ?? null;
      if (!issueNumber) return json({ error: "github_invalid_response" }, 502);
    }

    const today = new Date().toISOString().slice(0, 10);
    const { error: saveError } = await service.from("error_reports").upsert({
      fingerprint,
      issue_number: issueNumber,
      total_count: (existing?.total_count ?? 0) + count,
      day_count: existing?.day === today ? (existing?.day_count ?? 0) + 1 : 1,
      day: today,
      last_seen: new Date().toISOString(),
    });
    if (saveError) return json({ error: "report_store_unavailable" }, 503);
    accepted.push(id);
  }

  return json({ accepted });
});
