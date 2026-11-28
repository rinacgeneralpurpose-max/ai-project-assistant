"""Google OIDC, per-subject allowlists; isolated from legacy shared API-key auth.

No client-submitted actor ID, email or role is trusted.
"""
import os
from dataclasses import dataclass


class IdentityDenied(ValueError):
    pass


@dataclass(frozen=True)
class Identity:
    subject: str
    roles: frozenset


def enabled():
    return os.environ.get("ACTIVITY_WORKFLOW_ENABLED", "").lower() == "true"


def allowed(role):
    env_name = {
        "requester": "ACTIVITY_REQUESTER_SUBJECTS",
        "reviewer": "ACTIVITY_REVIEWER_SUBJECTS",
        "applier": "ACTIVITY_APPLIER_SUBJECTS",
        "recovery": "ACTIVITY_RECOVERY_SUBJECTS",
    }.get(role)
    if not env_name:
        raise ValueError("Unknown role")
    return {subject.strip() for subject in os.environ.get(env_name, "").split(",")
            if subject.strip()}


def verify_google_subject(token, *, verifier=None):
    """Verify a Google ID token and return its immutable subject.

    Enrollment does not require pre-existing allowlists or an enabled workflow.
    This permits an administrator to collect Google sub values securely before
    enabling any privileged activity endpoints. The caller authenticates itself;
    no lookup of other people's identities is available.
    """
    audience = os.environ.get("ACTIVITY_GOOGLE_CLIENT_ID", "")
    if not audience:
        raise IdentityDenied("Google Sign-In client is not configured")
    if not isinstance(token, str) or not token or len(token) > 12000:
        raise IdentityDenied("Valid identity token required")
    try:
        if verifier is None:
            from google.auth.transport.requests import Request
            from google.oauth2 import id_token
            claims = id_token.verify_oauth2_token(token, Request(), audience=audience)
        else:
            claims = verifier(token, audience)
    except Exception:
        raise IdentityDenied("Identity verification failed") from None
    if not isinstance(claims, dict) or claims.get("iss") not in (
            "https://accounts.google.com", "accounts.google.com"):
        raise IdentityDenied("Untrusted token issuer")
    if claims.get("aud") != audience or claims.get("email_verified") is not True:
        raise IdentityDenied("Invalid token audience or account")
    subject = claims.get("sub")
    if not isinstance(subject, str) or not subject or len(subject) > 200:
        raise IdentityDenied("Invalid account subject")
    return subject


def verify_google_token(token, *, verifier=None):
    if not enabled():
        raise IdentityDenied("Activity workflow is disabled")
    subject = verify_google_subject(token, verifier=verifier)
    roles = frozenset(role for role in ("requester", "reviewer", "applier", "recovery")
                      if subject in allowed(role))
    if not roles:
        raise IdentityDenied("Account is not allowlisted")
    return Identity(subject=subject, roles=roles)


def require_role(identity, role):
    if role not in identity.roles:
        raise IdentityDenied("Account is not authorized for this action")
    return identity
