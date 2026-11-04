#!/usr/bin/env python3
"""
scripts/set_admin_role.py

Promotes a SafeHer user to the 'security_room_admin' role using Firebase Admin SDK.
Usage:
    python scripts/set_admin_role.py <USER_UID>
    python scripts/set_admin_role.py --uid <USER_UID> --credentials /path/to/serviceAccountKey.json
"""

import argparse
import sys
import os

try:
    import firebase_admin
    from firebase_admin import credentials, firestore
except ImportError:
    print("Error: firebase_admin is not installed. Run 'pip install firebase-admin' first.")
    sys.exit(1)


def parse_args():
    parser = argparse.ArgumentParser(description="Promote a user to security_room_admin in SafeHer")
    parser.add_argument("pos_uid", nargs="?", help="Firebase Auth UID of the user to promote")
    parser.add_argument("--uid", dest="flag_uid", help="Firebase Auth UID of the user to promote")
    parser.add_argument("--credentials", "-c", dest="creds_path", default=None,
                        help="Path to serviceAccountKey.json (defaults to GOOGLE_APPLICATION_CREDENTIALS or default credentials)")
    parser.add_argument("--role", default="security_room_admin",
                        help="Role to assign (defaults to 'security_room_admin')")
    return parser.parse_args()


def init_firebase(creds_path: str = None):
    if firebase_admin._apps:
        return firestore.client()

    if creds_path and os.path.exists(creds_path):
        cred = credentials.Certificate(creds_path)
        firebase_admin.initialize_app(cred)
    elif os.environ.get("GOOGLE_APPLICATION_CREDENTIALS") and os.path.exists(os.environ["GOOGLE_APPLICATION_CREDENTIALS"]):
        cred = credentials.Certificate(os.environ["GOOGLE_APPLICATION_CREDENTIALS"])
        firebase_admin.initialize_app(cred)
    elif os.path.exists("serviceAccountKey.json"):
        cred = credentials.Certificate("serviceAccountKey.json")
        firebase_admin.initialize_app(cred)
    else:
        # Fall back to application default credentials
        try:
            cred = credentials.ApplicationDefault()
            firebase_admin.initialize_app(cred)
        except Exception:
            firebase_admin.initialize_app()

    return firestore.client()


def set_admin_role(uid: str, role: str = "security_room_admin", creds_path: str = None):
    if not uid or not uid.strip():
        print("Error: A non-empty user UID must be provided.")
        sys.exit(1)

    clean_uid = uid.strip()
    db = init_firebase(creds_path)

    user_ref = db.collection("users").document(clean_uid)
    doc = user_ref.get()

    if doc.exists:
        current_data = doc.to_dict()
        current_name = current_data.get("name", "Unknown")
        current_role = current_data.get("role", "user")
        print(f"Found user doc: UID={clean_uid}, Name='{current_name}', Current Role='{current_role}'")
        user_ref.update({"role": role})
    else:
        print(f"User document for UID '{clean_uid}' does not exist yet. Creating doc with role='{role}'...")
        user_ref.set({
            "uid": clean_uid,
            "role": role,
            "createdAt": firestore.SERVER_TIMESTAMP
        }, merge=True)

    print(f"Successfully promoted UID '{clean_uid}' to role '{role}'.")


def main():
    args = parse_args()
    uid = args.flag_uid or args.pos_uid
    if not uid:
        print("Error: Missing UID. Provide it as an argument: python scripts/set_admin_role.py <USER_UID>")
        sys.exit(1)

    try:
        set_admin_role(uid, role=args.role, creds_path=args.creds_path)
    except Exception as e:
        print(f"Failed to update role for UID '{uid}': {e}", file=sys.stderr)
        sys.exit(1)


if __name__ == "__main__":
    main()

