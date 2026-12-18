import "jsr:@supabase/functions-js/edge-runtime.d.ts";
import { createClient } from "npm:@supabase/supabase-js@2";

const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};

function json(body: Record<string, unknown>, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { ...corsHeaders, "Content-Type": "application/json" },
  });
}

function escapeHtml(value: string) {
  return value.replace(/[&<>"']/g, (ch) => ({
    "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;",
  })[ch] ?? ch);
}

Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: corsHeaders });
  if (req.method !== "POST") return json({ error: "Method not allowed" }, 405);

  const supabaseUrl = Deno.env.get("SUPABASE_URL");
  const anonKey = Deno.env.get("SUPABASE_ANON_KEY");
  const serviceKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
  const resendKey = Deno.env.get("RESEND_API_KEY");
  const recipient = Deno.env.get("MANAGER_NOTIFICATION_EMAIL");
  const sender = Deno.env.get("EMAIL_FROM");

  if (!supabaseUrl || !anonKey || !serviceKey) {
    return json({ error: "Supabase server configuration is incomplete" }, 503);
  }
  if (!resendKey || !recipient || !sender) {
    return json({
      error: "Email provider is not configured yet",
      requiredSecrets: ["RESEND_API_KEY", "MANAGER_NOTIFICATION_EMAIL", "EMAIL_FROM"],
    }, 503);
  }

  const authHeader = req.headers.get("Authorization") ?? "";
  const token = authHeader.startsWith("Bearer ") ? authHeader.slice(7) : "";
  if (!token) return json({ error: "Authentication required" }, 401);

  const userClient = createClient(supabaseUrl, anonKey, {
    global: { headers: { Authorization: `Bearer ${token}` } },
    auth: { persistSession: false, autoRefreshToken: false },
  });
  const { data: userData, error: userError } = await userClient.auth.getUser(token);
  if (userError || !userData.user) return json({ error: "Invalid session" }, 401);

  let body: { requestId?: string };
  try { body = await req.json(); } catch { return json({ error: "Invalid JSON" }, 400); }
  const requestId = body.requestId?.trim();
  if (!requestId || !/^[0-9a-f-]{36}$/i.test(requestId)) {
    return json({ error: "A valid requestId is required" }, 400);
  }

  const admin = createClient(supabaseUrl, serviceKey, {
    auth: { persistSession: false, autoRefreshToken: false },
  });

  const { data: requestRow, error: requestError } = await admin
    .from("manager_access_requests")
    .select("id, device_id, requester_uid, requester_name, status, notification_status, created_at")
    .eq("id", requestId)
    .maybeSingle();

  if (requestError) return json({ error: "Could not load request" }, 500);
  if (!requestRow || requestRow.requester_uid !== userData.user.id) {
    return json({ error: "Request not found" }, 404);
  }
  if (requestRow.status !== "PENDING") return json({ error: "Request is no longer pending" }, 409);
  if (requestRow.notification_status === "SENT") return json({ ok: true, alreadySent: true });
  if (requestRow.notification_status === "SENDING") return json({ ok: true, inProgress: true }, 202);

  const { data: claimed, error: claimError } = await admin
    .from("manager_access_requests")
    .update({ notification_status: "SENDING", notification_error: null })
    .eq("id", requestId)
    .eq("status", "PENDING")
    .in("notification_status", ["PENDING", "FAILED"])
    .select("id")
    .maybeSingle();

  if (claimError) return json({ error: "Could not claim notification" }, 500);
  if (!claimed) return json({ ok: true, alreadyProcessing: true }, 202);

  const { data: device, error: deviceError } = await admin
    .from("devices")
    .select("display_name")
    .eq("device_id", requestRow.device_id)
    .maybeSingle();

  const requesterEmail = userData.user.email ?? "לא נמסרה כתובת מייל";
  const requesterName = requestRow.requester_name?.trim() || userData.user.user_metadata?.full_name || "משתמש";
  const deviceName = device?.display_name?.trim() || requestRow.device_id;
  const html = `
    <div dir="rtl" style="font-family:Arial,sans-serif;line-height:1.7">
      <h2>בקשת הרשאת מנהל חדשה — מנעול</h2>
      <p>התקבלה בקשה חדשה שממתינה לאישור Root Admin.</p>
      <p><b>מבקש:</b> ${escapeHtml(String(requesterName))}</p>
      <p><b>כתובת החשבון:</b> ${escapeHtml(requesterEmail)}</p>
      <p><b>מכשיר:</b> ${escapeHtml(String(deviceName))}</p>
      <p><b>מזהה בקשה:</b> ${escapeHtml(requestId)}</p>
      <p>הבקשה אינה מעניקה הרשאות בפני עצמה. ההרשאה תופעל רק לאחר אישור מפורש במערכת.</p>
    </div>`;

  try {
    const response = await fetch("https://api.resend.com/emails", {
      method: "POST",
      headers: {
        "Authorization": `Bearer ${resendKey}`,
        "Content-Type": "application/json",
      },
      body: JSON.stringify({
        from: sender,
        to: [recipient],
        subject: "בקשת הרשאת מנהל חדשה — מנעול",
        html,
      }),
    });

    const responseText = await response.text();
    if (!response.ok) {
      await admin.from("manager_access_requests").update({
        notification_status: "FAILED",
        notification_error: responseText.slice(0, 500),
      }).eq("id", requestId);
      return json({ error: "Email provider rejected the message" }, 502);
    }

    const { error: updateError } = await admin.from("manager_access_requests").update({
      notification_status: "SENT",
      notification_sent_at: new Date().toISOString(),
      notification_error: null,
    }).eq("id", requestId);

    if (updateError) return json({ error: "Email sent, but status update failed" }, 500);
    return json({ ok: true, sent: true, deviceLookupWarning: Boolean(deviceError) });
  } catch {
    await admin.from("manager_access_requests").update({
      notification_status: "FAILED",
      notification_error: "Provider request failed",
    }).eq("id", requestId);
    return json({ error: "Could not contact email provider" }, 502);
  }
});
