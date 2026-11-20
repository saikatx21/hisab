/**
 * Email sending via Resend's HTTPS API — one function, swappable provider.
 *
 * Chosen over Cloudflare's own Email Workers send_email binding because that
 * binding needs a verified sending domain configured in the Cloudflare
 * dashboard first (a manual step outside this session, same class of
 * blocker as the keystore/wrangler-login gaps earlier). Resend needs only
 * one API key.
 *
 * env.RESEND_API_KEY must be set via `wrangler secret put RESEND_API_KEY`.
 * env.RESEND_FROM_ADDRESS is the verified sender (e.g. 'Hisab <noreply@yourdomain>'
 * once a domain is verified in Resend; Resend's own onboarding sandbox
 * sender works for testing before that).
 */

export class EmailError extends Error {
  constructor(message, status = 502) {
    super(message);
    this.status = status;
  }
}

/**
 * Send one email. Throws EmailError on missing configuration or a non-2xx
 * response from Resend — callers must not swallow this: an OTP that silently
 * failed to send would leave a user stuck with no code and no error.
 */
export async function sendEmail({ to, subject, body }, env) {
  const from = env.RESEND_FROM_ADDRESS || env.EMAIL_FROM || 'Hisab <onboarding@resend.dev>';
  if (typeof to !== 'string' || !to.includes('@')) {
    throw new EmailError('a valid recipient email is required', 400);
  }

  // A configured Workers Email binding sends without a provider API key and
  // keeps local tests and self-hosted deployments offline. Resend remains the
  // fallback provider when only its key is configured.
  if (env.EMAIL && typeof env.EMAIL.send === 'function') {
    await env.EMAIL.send({ to, from, subject, text: body });
    return;
  }

  const apiKey = env.RESEND_API_KEY;
  if (typeof apiKey !== 'string' || !apiKey) {
    throw new EmailError('email is not configured (EMAIL binding or RESEND_API_KEY)', 500);
  }

  const res = await fetch('https://api.resend.com/emails', {
    method: 'POST',
    headers: {
      Authorization: `Bearer ${apiKey}`,
      'Content-Type': 'application/json',
    },
    body: JSON.stringify({
      from,
      to: [to],
      subject,
      text: body,
    }),
  });

  if (!res.ok) {
    const detail = await res.text().catch(() => '');
    throw new EmailError(`Resend rejected the email (${res.status}): ${detail.slice(0, 200)}`);
  }
}

/** The one OTP email template this app sends, for both signup and 2FA. */
export function otpEmailBody(code, purpose) {
  const context = purpose === 'login_2fa'
    ? 'to finish signing in'
    : 'to verify your email and finish creating your account';
  return `Your Hisab verification code is ${code}\n\nUse this code ${context}. It expires in 10 minutes.\n\nIf you did not request this, you can ignore this email.`;
}
