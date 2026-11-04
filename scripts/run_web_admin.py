#!/usr/bin/env python3
"""
scripts/run_web_admin.py

Starts a local web server for the SafeHer Security Room Web Dashboard
and opens it in your default web browser.

Usage:
    python scripts/run_web_admin.py
    python scripts/run_web_admin.py --port 8080
"""

import http.server
import socketserver
import os
import sys
import webbrowser
import argparse

def main():
    parser = argparse.ArgumentParser(description="Run SafeHer Web Admin Dashboard")
    parser.add_argument("--port", type=int, default=3000, help="Port to serve on (default: 3000)")
    parser.add_argument("--no-browser", action="store_true", help="Do not open browser automatically")
    args = parser.parse_args()

    project_root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
    web_admin_dir = os.path.join(project_root, "web_admin")

    if not os.path.exists(web_admin_dir):
        print(f"Error: web_admin directory not found at {web_admin_dir}", file=sys.stderr)
        sys.exit(1)

    os.chdir(web_admin_dir)

    class CustomHandler(http.server.SimpleHTTPRequestHandler):
        def end_headers(self):
            # Disable caching for instant local development updates
            self.send_header('Cache-Control', 'no-cache, no-store, must-revalidate')
            self.send_header('Pragma', 'no-cache')
            self.send_header('Expires', '0')
            super().end_headers()

    port = args.port
    max_retries = 5

    for attempt in range(max_retries):
        try:
            with socketserver.TCPServer(("", port), CustomHandler) as httpd:
                url = f"http://localhost:{port}"
                print("=" * 65)
                print("  [SafeHer] Security Operations Center (Web Admin)")
                print("=" * 65)
                print(f"  * Running locally at: {url}")
                print("  * Directory served:   web_admin/")
                print("  * Firebase Backend:   safeher-e0120")
                print("=" * 65)
                print("  Press Ctrl+C to stop the dashboard server.")
                print("=" * 65)

                if not args.no_browser:
                    webbrowser.open(url)

                httpd.serve_forever()
        except OSError as e:
            if "Address already in use" in str(e) or getattr(e, 'errno', 0) in (98, 10048):
                print(f"Port {port} is busy, trying port {port + 1}...")
                port += 1
            else:
                raise e
        except KeyboardInterrupt:
            print("\nShutting down Security Operations Center server.")
            break

if __name__ == "__main__":
    main()

