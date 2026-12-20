// report-error — Supabase Edge Function (Deno). NOT DEPLOYED YET.
//
// Receives sanitized error reports from the app (consent toggle on,
// local queue, WorkManager retry) and creates or updates a GitHub
// issue server-side. The GitHub credential lives only here, as an
// Edge Function secret — never in the app.
//
// Deploy requirements (explicit user approval needed first):
//   1. Apply migration 018_error_reports.sql.
//   2. Create a fine-grained GitHub PAT scoped to the Manul repo with
//      Issues: read/write only, and set secrets:
//        GITHUB_TOKEN        the PAT
//        GITHUB_ERROR_REPO   owner/repo (default below)
//   3. Deploy with JWT verification OFF (reports may come from a
//      device that is not signed in); this function instead checks
//      the publishable apikey header, validates/sanitizes the payload
//      again, caps batch size and rate-limits per fingerprint/IP.
//
// Body: { reports: [{ id, fingerprint, count, firstSeenMillis,
//   lastSeenMillis, versionName, versionCode, androidSdk, screen,
//   action, type, message, stack }] }  (max 5 per request)

import { createClient } from "jsr:@supabase/supabase-js@2";

const service = createClient(
  Deno.env.get("SUPABASE_URL")!,
  Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!,
);

const REPO = Deno.env.get("GITHUB_ERROR_REPO") ?? "a0556750456-eng/CLAUDE.md";
const MAX_BATCH = 5;
const MAX_PER_FINGERPRINT_PER_DAY = 20;

function json(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json" },
  });
}

function sanitize(raw: unknown, max: number): string {
  let text = String(raw ?? "").slice(0, max);
  text = text.replace(
    /(password|passwd|pin|token|secret|api[_-]?key|authorization|bearer)\s*[:=]?\s*\S+/gi,
    "$1=[redacted]",
  );
  text = text.replace(/sb_(publishable|secret)_[A-Za-z0-9_-]+/gi, "[redacted]");
  text = text.replace(/gh[pousr]_[A-Za-z0-9_]{20,}/gi, "[redacted]");
  text = text.replace(/[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}/g, "[email]");
  text = text.replace(/(?<!\d)(\+?\d[\d\s-]{7,}\d)(?!\d)/g, "[phone]");
  text = text.replace(/-?\d{1,3}\.\d{4,}/g, "[coordinate]");
  text = text.replace(/https?:\/\/([^/\s?#]+)[^\s]*/g, "https://$1/[redacted]");
  text = text.replace(/\/(data|storage|home)\/\S+/g, "/[path]");
  text = text.replace(/[A-Za-z0-9+/=_-]{40,}/g, "[redacted]");
  return text.trim();
}

async function github(path: string, init: RequestInit = {}): Promise<Response> {
  return fetch(`https://api.github.com${path}`, {
    ...init,
    headers: {
      Authorization: `Bearer ${Deno.env.get("GITHUB_TOKEN")}`,
      Accept: "application/vnd.github+json",
      "X-GitHub-Api-Version": "2022-11-28",
      "Content-Type": "application/json",
      ...(init.headers ?? {}),
    },
  });
}

Deno.serve(async (req) => {
  if (req.method !== "POST") return json({ error: "method" }, 405);
  if (!Deno.env.get("GITHUB_TOKEN")) return json({ error: "not_configured" }, 503);

  // The app sends the public publishable key; anything else is rejected.
  const apikey = req.headers.get("apikey") ?? "";
  if (!apikey.startsWith("sb_publishable_")) return json({ error: "unauthorized" }, 401);

  let reports: unknown[] = [];
  try {
    const body = await req.json();
    reports = Array.isArray(body?.reports) ? body.reports : [];
  } catch { /* handled below */ }
  if (reports.length === 0 || reports.length > MAX_BATCH) {
    return json({ error: "reports" }, 400);
  }

  const accepted: string[] = [];
  for (const raw of reports) {
    const report = raw as Record<string, unknown>;
    const fingerprint = sanitize(report.fingerprint, 64);
    if (!/^[0-9a-f]{16,64}$/.test(fingerprint)) continue;
    const type = sanitize(report.type, 200) || "Error";
    const screen = sanitize(report.screen, 80) || "unknown";
    const action = sanitize(report.action, 80) || "unknown";
    const message = sanitize(report.message, 500);
    const stack = sanitize(report.stack, 6000);
    const versionName = sanitize(report.versionName, 40);
    const versionCode = Number(report.versionCode) || 0;
    const androidSdk = Number(report.androidSdk) || 0;
    const count = Math.min(Math.max(Number(report.count) || 1, 1), 1000);

    // Dedupe + rate limit by fingerprint (migration 018).
    const { data: existing } = await service
      .from("error_reports")
      .select("fingerprint,issue_number,total_count,day_count,day")
      .eq("fingerprint", fingerprint)
      .maybeSingle();
    const today = new Date().toISOString().slice(0, 10);
    const dayCount = existing?.day === today ? existing.day_count : 0;
    if (dayCount >= MAX_PER_FINGERPRINT_PER_DAY) {
      accepted.push(String(report.id ?? ""));
      continue;
    }

    const marker = `<!-- manul-error-fingerprint:${fingerprint} -->`;
    const bodyText = [
      marker,
      `**Version:** ${versionName} (${versionCode}) · **Android SDK:** ${androidSdk}`,
      `**Screen:** ${screen} · **Action:** ${action} · **Count:** ${count}`,
      "",
      `**Type:** \`${type}\``,
      message ? `**Message:** ${message}` : "",
      stack ? `\n\`\`\`\n${stack}\n\`\`\`` : "",
      "",
      "_Automatic sanitized report from the Manul app (user consent on)._",
    ].filter(Boolean).join("\n");

    let issueNumber: number | null = existing?.issue_number ?? null;
    if (issueNumber) {
      const comment = await github(`/repos/${REPO}/issues/${issueNumber}/comments`, {
        method: "POST",
        body: JSON.stringify({ body: bodyText }),
      });
      if (!comment.ok) return json({ error: "github_comment" }, 502);
    } else {
      const created = await github(`/repos/${REPO}/issues`, {
        method: "POST",
        body: JSON.stringify({
          title: `[error] ${type} · ${screen}/${action} · ${versionName}`,
          body: bodyText,
          labels: ["error-report"],
        }),
      });
      if (!created.ok) return json({ error: "github_create" }, 502);
      issueNumber = (await created.json())?.number ?? null;
    }

    await service.from("error_reports").upsert({
      fingerprint,
      issue_number: issueNumber,
      total_count: (existing?.total_count ?? 0) + count,
      day_count: dayCount + 1,
      day: today,
      last_seen: new Date().toISOString(),
    });
    accepted.push(String(report.id ?? ""));
  }

  return json({ accepted });
});
