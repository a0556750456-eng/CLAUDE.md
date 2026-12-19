// notify-manager-request — Supabase Edge Function (Deno).
//
// Called by the app (user JWT required) right after a manager access
// request row is created, and again on explicit retry. Body: { requestId }
// only — everything else is loaded server-side, so a caller cannot forge
// the email content or recipient. The email grants nothing; approval
// happens only in the app by the Root Admin (migration 012).
//
// Flow: verify caller is the requester and the request is PENDING ->
// claim notification_status PENDING/FAILED -> SENDING (atomic, so retries
// and double taps send once) -> send via Resend -> SENT, or FAILED on any
// error so the app can offer retry of the same request.
//
// Secrets (Edge Function secrets, never in the app/repo):
//   RESEND_API_KEY            Resend API key
//   MANAGER_NOTIFICATION_EMAIL  Root Admin inbox
//   EMAIL_FROM                verified-domain sender, e.g. Manul <noreply@…>
// SUPABASE_URL / SUPABASE_SERVICE_ROLE_KEY / SUPABASE_ANON_KEY are
// provided by the platform.

import { createClient } from "jsr:@supabase/supabase-js@2";

const service = createClient(
  Deno.env.get("SUPABASE_URL")!,
  Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!,
);

function json(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json" },
  });
}

Deno.serve(async (req) => {
  if (req.method !== "POST") return json({ error: "method" }, 405);

  const auth = req.headers.get("Authorization") ?? "";
  const userClient = createClient(
    Deno.env.get("SUPABASE_URL")!,
    Deno.env.get("SUPABASE_ANON_KEY")!,
    { global: { headers: { Authorization: auth } } },
  );
  const { data: userData, error: userError } = await userClient.auth.getUser();
  if (userError || !userData.user) return json({ error: "unauthorized" }, 401);

  let requestId = "";
  try {
    requestId = String((await req.json())?.requestId ?? "");
  } catch { /* handled below */ }
  if (!/^[0-9a-fA-F-]{36}$/.test(requestId)) return json({ error: "requestId" }, 400);

  const { data: row, error: loadError } = await service
    .from("manager_access_requests")
    .select("id,device_id,requester_uid,requester_name,status,notification_status,created_at")
    .eq("id", requestId)
    .maybeSingle();
  if (loadError) return json({ error: "load" }, 500);
  if (!row) return json({ error: "not_found" }, 404);
  if (row.requester_uid !== userData.user.id) return json({ error: "forbidden" }, 403);
  if (row.status !== "PENDING") return json({ ok: true, skipped: row.status });
  const { data: device } = await service
    .from("devices")
    .select("root_admin_access_allowed")
    .eq("device_id", row.device_id)
    .maybeSingle();
  if (!device?.root_admin_access_allowed) {
    return json({ ok: true, skipped: "root_admin_access_disabled" });
  }
  if (row.notification_status === "SENT") return json({ ok: true, alreadySent: true });

  // Atomic claim: only one caller moves PENDING/FAILED -> SENDING.
  const { data: claimed, error: claimError } = await service
    .from("manager_access_requests")
    .update({ notification_status: "SENDING" })
    .eq("id", requestId)
    .in("notification_status", ["PENDING", "FAILED"])
    .select("id");
  if (claimError) return json({ error: "claim" }, 500);
  if (!claimed?.length) return json({ ok: true, inProgress: true });

  const fail = async (reason: string) => {
    await service.from("manager_access_requests")
      .update({ notification_status: "FAILED" }).eq("id", requestId);
    return json({ error: reason }, 502);
  };

  const apiKey = Deno.env.get("RESEND_API_KEY");
  const to = Deno.env.get("MANAGER_NOTIFICATION_EMAIL");
  const from = Deno.env.get("EMAIL_FROM");
  if (!apiKey || !to || !from) return fail("email_not_configured");

  const name = String(row.requester_name ?? "").slice(0, 80) || "ללא שם";
  const res = await fetch("https://api.resend.com/emails", {
    method: "POST",
    headers: {
      Authorization: `Bearer ${apiKey}`,
      "Content-Type": "application/json",
      // Same request retried after a network cut must not double-send.
      "Idempotency-Key": `manager-request-${requestId}`,
    },
    body: JSON.stringify({
      from,
      to: [to],
      subject: "מנעול: בקשת אישור מנהל חדשה",
      text: [
        `התקבלה בקשת אישור מנהל במנעול.`,
        `שם המבקש: ${name}`,
        `מזהה מכשיר: ${row.device_id}`,
        `מזהה בקשה: ${requestId}`,
        `נוצרה: ${row.created_at}`,
        ``,
        `המייל עצמו לא מאשר כלום. לאישור או דחייה פתח את מנעול ← ניהול מרחוק ← אישור מנהל ראשי.`,
      ].join("\n"),
    }),
  }).catch(() => null);
  if (!res?.ok) return fail("resend_failed");

  await service.from("manager_access_requests")
    .update({ notification_status: "SENT" }).eq("id", requestId);
  return json({ ok: true, sent: true });
});
