// notify-remote-sync — Supabase Edge Function (Deno).
//
// Fired by Database Webhooks when new remote work is waiting, so the
// target phone wakes by push instead of polling Supabase:
//   remote_commands INSERT            -> managed device owner
//   chat_messages   INSERT (ADMIN)    -> managed device owner
//   chat_messages   INSERT (MANAGED)  -> approved admins of the device
//   unlock_requests UPDATE -> APPROVED -> managed device owner
//   pairing_requests INSERT           -> managed device owner
//
// Sends a data-only, NORMAL-priority FCM message { type: "remote_sync" }.
 // This is background synchronization, not a user-visible alert. Firebase
 // reserves HIGH priority for time-sensitive messages that immediately
 // produce a user-visible notification; normal priority avoids high-priority
 // deprioritization and lets Android batch delivery during Doze.
// No settings or message content travel in the push; the device pulls
// and applies everything from Supabase automatically on wake.
//
// Secrets (Supabase Edge Function secrets, never in the app/repo):
//   FCM_SERVICE_ACCOUNT_JSON  Firebase service-account JSON (string)
//   REMOTE_PUSH_WEBHOOK_SECRET  shared secret sent by the webhooks as
//                               header x-manul-webhook-secret
// SUPABASE_URL / SUPABASE_SERVICE_ROLE_KEY are provided by the platform.

import { createClient } from "jsr:@supabase/supabase-js@2";

const supabase = createClient(
  Deno.env.get("SUPABASE_URL")!,
  Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!,
);

function b64url(data: Uint8Array | string): string {
  const bytes = typeof data === "string" ? new TextEncoder().encode(data) : data;
  return btoa(String.fromCharCode(...bytes))
    .replaceAll("+", "-").replaceAll("/", "_").replaceAll("=", "");
}

async function googleAccessToken(): Promise<{ token: string; projectId: string }> {
  const sa = JSON.parse(Deno.env.get("FCM_SERVICE_ACCOUNT_JSON")!);
  const now = Math.floor(Date.now() / 1000);
  const header = b64url(JSON.stringify({ alg: "RS256", typ: "JWT" }));
  const claims = b64url(JSON.stringify({
    iss: sa.client_email,
    scope: "https://www.googleapis.com/auth/firebase.messaging",
    aud: "https://oauth2.googleapis.com/token",
    iat: now,
    exp: now + 3600,
  }));
  const pem = sa.private_key.replace(/-----[^-]+-----/g, "").replace(/\s/g, "");
  const der = Uint8Array.from(atob(pem), (c) => c.charCodeAt(0));
  const key = await crypto.subtle.importKey(
    "pkcs8", der, { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" }, false, ["sign"],
  );
  const sig = new Uint8Array(
    await crypto.subtle.sign("RSASSA-PKCS1-v1_5", key, new TextEncoder().encode(`${header}.${claims}`)),
  );
  const jwt = `${header}.${claims}.${b64url(sig)}`;
  const res = await fetch("https://oauth2.googleapis.com/token", {
    method: "POST",
    headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({
      grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer",
      assertion: jwt,
    }),
  });
  if (!res.ok) throw new Error(`Google token exchange failed: ${res.status}`);
  return { token: (await res.json()).access_token, projectId: sa.project_id };
}

async function recipientUserIds(table: string, record: Record<string, unknown>): Promise<string[]> {
  const deviceId = String(record.device_id ?? "");
  if (!deviceId) return [];
  const { data: device } = await supabase
    .from("devices").select("owner_uid").eq("device_id", deviceId).maybeSingle();
  const owner = device?.owner_uid as string | undefined;
  if (table === "chat_messages" && record.sender_role === "MANAGED") {
    const { data: admins } = await supabase
      .from("approved_admins").select("admin_uid").eq("device_id", deviceId);
    return (admins ?? []).map((a) => a.admin_uid as string);
  }
  if (table === "unlock_requests" && record.status !== "APPROVED") return [];
  return owner ? [owner] : [];
}

Deno.serve(async (req) => {
  if (req.headers.get("x-manul-webhook-secret") !== Deno.env.get("REMOTE_PUSH_WEBHOOK_SECRET")) {
    return new Response("unauthorized", { status: 401 });
  }
  const payload = await req.json().catch(() => null);
  const table = String(payload?.table ?? "");
  const record = (payload?.record ?? {}) as Record<string, unknown>;
  const userIds = await recipientUserIds(table, record);
  if (userIds.length === 0) return Response.json({ sent: 0 });

  const { data: rows } = await supabase
    .from("push_tokens").select("token").in("user_uid", userIds);
  const tokens = (rows ?? []).map((r) => r.token as string);
  if (tokens.length === 0) return Response.json({ sent: 0, reason: "no tokens" });

  const { token: accessToken, projectId } = await googleAccessToken();
  let sent = 0;
  for (const token of tokens) {
    const res = await fetch(
      `https://fcm.googleapis.com/v1/projects/${projectId}/messages:send`,
      {
        method: "POST",
        headers: {
          Authorization: `Bearer ${accessToken}`,
          "Content-Type": "application/json",
        },
        body: JSON.stringify({
          message: {
            token,
            data: { type: "remote_sync" },
            android: { priority: "NORMAL", collapse_key: "remote_sync" },
          },
        }),
      },
    );
    if (res.ok) {
      sent++;
    } else if (res.status === 404 || res.status === 400) {
      // Unregistered/invalid token: prune it so it is never retried.
      await supabase.from("push_tokens").delete().eq("token", token);
    }
  }
  return Response.json({ sent });
});
