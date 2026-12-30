#!/usr/bin/env python3
"""Send/update Pocket Motor CI and release notifications on Telegram.

Uses only the Python 3 standard library. Modes:
  ci-start            send the initial "building" message; writes message_id to GITHUB_OUTPUT
  ci-finish           edit that message with the final result and reply with built APK files
  release <dist-dir>  send release notes and the signed SDJUPocket-v*.apk asset to channel/group
"""
import hashlib
import json
import mimetypes
import os
import subprocess
import sys
import urllib.error
import urllib.parse
import urllib.request
import uuid

MAX_UPLOAD_BYTES = 50 * 1024 * 1024
NO_PREVIEW = json.dumps({"is_disabled": True})


def env(name, default=""):
    return os.environ.get(name, default).strip()


def split_text(text, limit=3900):
    chunks, current = [], ""
    for line in text.splitlines():
        while len(line) > limit:
            if current:
                chunks.append(current)
                current = ""
            chunks.append(line[:limit])
            line = line[limit:]
        candidate = line if not current else current + "\n" + line
        if len(candidate) > limit:
            chunks.append(current)
            current = line
        else:
            current = candidate
    if current or not chunks:
        chunks.append(current)
    return [chunk for chunk in chunks if chunk]


class InvalidReply(RuntimeError):
    """A rejected reply can be sent without reply parameters."""


def call(token, method, fields, files=None):
    base = env("TG_API_BASE", "https://api.telegram.org").rstrip("/")
    url = f"{base}/bot{token}/{method}"
    if files:
        boundary = "----dsh" + uuid.uuid4().hex
        parts = []
        for key, value in fields.items():
            parts.append(
                f'--{boundary}\r\nContent-Disposition: form-data; name="{key}"\r\n\r\n{value}\r\n'.encode()
            )
        for field, path in files:
            filename = os.path.basename(path)
            mime = mimetypes.guess_type(filename)[0] or "application/octet-stream"
            with open(path, "rb") as handle:
                content = handle.read()
            parts.append(
                f'--{boundary}\r\nContent-Disposition: form-data; name="{field}"; filename="{filename}"\r\n'
                f"Content-Type: {mime}\r\n\r\n".encode() + content + b"\r\n"
            )
        parts.append(f"--{boundary}--\r\n".encode())
        body = b"".join(parts)
        headers = {"Content-Type": f"multipart/form-data; boundary={boundary}"}
    else:
        body = urllib.parse.urlencode(fields).encode()
        headers = {"Content-Type": "application/x-www-form-urlencoded"}
    request = urllib.request.Request(url, data=body, headers=headers)
    try:
        with urllib.request.urlopen(request, timeout=120) as response:
            payload = json.loads(response.read().decode("utf-8"))
    except urllib.error.HTTPError as error:
        # Do not print the request URL (it contains the bot token).
        if error.code == 400 and "reply_parameters" in fields:
            raise InvalidReply("Telegram rejected document reply") from None
        raise RuntimeError(f"Telegram {method} failed (HTTP {error.code})") from None
    except Exception as error:
        raise RuntimeError(f"Telegram {method} failed ({type(error).__name__})") from None
    if not payload.get("ok"):
        raise RuntimeError(
            f"Telegram {method} rejected: {payload.get('description')} (code {payload.get('error_code')})"
        )
    return payload


def sha256(path):
    digest = hashlib.sha256()
    with open(path, "rb") as handle:
        for block in iter(lambda: handle.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


def git_commit_message():
    try:
        return subprocess.check_output(["git", "log", "-1", "--format=%B"], text=True, timeout=10).strip()
    except Exception:
        return ""


def commit_rows():
    message = env("COMMIT_MESSAGE") or git_commit_message()
    lines = message.splitlines()
    subject = lines[0].strip() if lines else "(no commit message)"
    if len(subject) > 240:
        subject = subject[:240] + "…"
    details = "\n".join(lines[1:]).strip()
    if len(details) > 500:
        details = details[:500] + "…"
    sha = env("SHA")
    repo = env("GITHUB_REPOSITORY")
    rows = [
        f"分支：{env('REF_NAME')} · {env('EVENT_NAME')}",
        f"提交：{sha[:7]} {subject}",
        f"作者：{env('ACTOR')}",
    ]
    if details:
        rows.append(details)
    rows += [
        f"提交：{env('COMMIT_URL') or f'https://github.com/{repo}/commit/{sha}'}",
        f"运行：{env('RUN_URL')}",
    ]
    return rows


def deliver(token, chats, text, documents=()):
    for chat in chats:
        for chunk in split_text(text):
            call(
                token,
                "sendMessage",
                {"chat_id": chat, "text": chunk, "link_preview_options": NO_PREVIEW},
            )
        for path, caption in documents:
            call(token, "sendDocument", {"chat_id": chat, "caption": caption[:1024]}, [("document", path)])


def ci_title():
    return "【口袋电机 Dev CI】" if env("APK_MODULE") == "shell" else "【口袋电机 CI】"


def ci_start():
    token = env("TG_BOT_TOKEN")
    chat = env("TG_CHANNEL_ID")
    if not token or not chat:
        print("::notice::CI Telegram notifications not configured.")
        return
    text = "\n".join([ci_title() + "⏳ 构建中…", *commit_rows()])
    payload = call(
        token,
        "sendMessage",
        {"chat_id": chat, "text": text, "link_preview_options": NO_PREVIEW},
    )
    message_id = (payload.get("result") or {}).get("message_id")
    print(f"CI start message sent: message_id={message_id}")
    output = os.environ.get("GITHUB_OUTPUT")
    if output and message_id is not None:
        with open(output, "a", encoding="utf-8") as handle:
            handle.write(f"message_id={message_id}\n")


def send_file_reply(token, chat, message_id, path, caption):
    fields = {"chat_id": chat, "caption": caption[:1024]}
    if message_id and str(message_id).isdigit():
        fields["reply_parameters"] = json.dumps(
            {"message_id": int(message_id), "allow_sending_without_reply": True}
        )
    try:
        call(token, "sendDocument", fields, [("document", path)])
    except InvalidReply as first_error:
        # Channels or older clients may reject replies; deliver the file on its own.
        print(f"reply failed ({first_error}); retrying without reply", file=sys.stderr)
        fallback = {"chat_id": chat, "caption": caption[:1024]}
        call(token, "sendDocument", fallback, [("document", path)])


def ci_finish():
    token = env("TG_BOT_TOKEN")
    chat = env("TG_CHANNEL_ID")
    if not token or not chat:
        print("::notice::CI Telegram notifications not configured.")
        return
    build = env("BUILD_OUTCOME", "unknown")
    upload = env("UPLOAD_OUTCOME", "unknown")
    signing = env("SIGN_OUTCOME", "unknown")
    signed = env("RELEASE_SIGNED") == "true"
    status = env("JOB_STATUS", "unknown")
    ok = status == "success" and build == signing == upload == "success"
    if status == "cancelled":
        label = "⏹ 已取消"
    elif not ok:
        label = "❌ 未通过"
    elif signed:
        label = "✅ 成功"
    else:
        label = "⚠️ 构建成功，未配置 CI 签名"
    sha = env("SHA")
    message_id = env("TG_MESSAGE_ID")
    rows = [ci_title() + label, *commit_rows()]
    documents, skipped = [], []
    if ok:
        dev = env("APK_MODULE") == "shell"
        packages = [(env("DEBUG_APK"), "Dev Debug 调试包" if dev else "Debug 调试包")]
        if signed:
            kind = "Dev Release 测试包（CI 专用签名，与正式版共存）" if dev else "Release 测试包（CI 专用签名，不能覆盖正式版）"
            packages.append((env("RELEASE_APK"), kind))
        else:
            rows.append("未签名的 Release 仅保留在 Actions 构建产物中。")
        for path, kind in packages:
            if not path or not os.path.isfile(path):
                continue
            size = os.path.getsize(path)
            name = os.path.basename(path)
            if size > MAX_UPLOAD_BYTES:
                skipped.append(f"{name}（{size / 1048576:.1f} MB 超过 Telegram 50 MB 上传限制）")
                continue
            digest = sha256(path)
            caption = f"{name} · {size / 1048576:.1f} MB · {kind} · {sha[:7]}\nSHA-256: {digest}"
            documents.append((path, caption, name))
        if documents:
            rows.append("产物：" + "、".join(name for _, _, name in documents))
        else:
            rows.append("产物：未找到可发送的 APK（请查看运行日志）")
        if skipped:
            rows.append("未上传：" + "；".join(skipped))
        if env("ARTIFACT_URL"):
            rows.append(f"下载构建产物：{env('ARTIFACT_URL')}")
    else:
        rows.append(f"构建 {build} · 签名 {signing} · 上传 {upload}，未发送 APK")
    text = "\n".join(rows)
    edited = False
    if message_id.isdigit():
        try:
            call(
                token,
                "editMessageText",
                {
                    "chat_id": chat,
                    "message_id": message_id,
                    "text": text,
                    "link_preview_options": NO_PREVIEW,
                },
            )
            edited = True
        except Exception as error:
            print(f"editMessageText failed ({error}); sending a new message", file=sys.stderr)
    if not edited:
        payload = call(
            token,
            "sendMessage",
            {"chat_id": chat, "text": text, "link_preview_options": NO_PREVIEW},
        )
        result = payload.get("result") or {}
        if result.get("message_id") is not None:
            message_id = str(result["message_id"])
    failed = []
    for path, caption, name in documents:
        try:
            send_file_reply(token, chat, message_id, path, caption)
        except (RuntimeError, OSError):
            failed.append(name)
    if failed:
        raise SystemExit("Telegram document delivery failed: " + ", ".join(failed))
    print(
        f"CI finish notification sent: edited={edited}, message_id={message_id}, "
        f"documents={len(documents)}, skipped={len(skipped)}"
    )


def github_request(url, token, accept="application/vnd.github+json"):
    request = urllib.request.Request(
        url,
        headers={
            "Accept": accept,
            "X-GitHub-Api-Version": "2022-11-28",
        },
    )
    # Asset redirects to storage hosts must not forward repository credentials.
    request.add_unredirected_header("Authorization", f"Bearer {token}")
    return urllib.request.urlopen(request, timeout=180)


def github_json(url, token):
    with github_request(url, token) as response:
        return json.loads(response.read().decode("utf-8"))


def github_download(url, token, target):
    with github_request(url, token, "application/octet-stream") as response, open(target, "wb") as output:
        while True:
            block = response.read(1024 * 1024)
            if not block:
                break
            output.write(block)


def release_main(dist):
    token = env("TG_BOT_TOKEN")
    channel = env("TG_CHANNEL_ID")
    group = env("TG_GROUP_ID")
    if not token or not channel:
        raise SystemExit("missing TG_BOT_TOKEN or TG_CHANNEL_ID")
    tag = env("TAG")
    repo = env("GITHUB_REPOSITORY")
    api = env("GITHUB_API_URL", "https://api.github.com").rstrip("/")
    github_token = env("GITHUB_TOKEN")
    if not tag:
        raise SystemExit("missing TAG")
    if not github_token:
        raise SystemExit("missing GITHUB_TOKEN")
    release = github_json(
        f"{api}/repos/{repo}/releases/tags/{urllib.parse.quote(tag, safe='')}", github_token
    )
    os.makedirs(dist, exist_ok=True)
    rows = [
        f"【口袋电机发布】{release.get('name') or tag}",
        f"标签：{release.get('tag_name') or tag}",
        release.get("html_url") or "",
    ]
    body = (release.get("body") or "").strip()
    rows += ["", body or "（Release 未填写更新记录，请查看 CHANGELOG 或 Release 页面）"]
    documents = []
    for asset in release.get("assets") or []:
        name = asset.get("name") or ""
        if not (name.startswith("SDJUPocket-v") and name.endswith(".apk")):
            continue
        if int(asset.get("size") or 0) > MAX_UPLOAD_BYTES:
            rows.append(f"⚠️ 正式包 {name} 超过 Telegram 50 MB 上传限制，请到 Release 页面下载")
            continue
        target = os.path.join(dist, os.path.basename(name))
        github_download(asset["url"], github_token, target)
        digest = sha256(target)
        size_mb = os.path.getsize(target) / 1048576
        rows.append(f"正式包：{name} · {size_mb:.1f} MB · SHA-256 {digest}")
        caption = f"{tag} 正式包 · {name} · {size_mb:.1f} MB\nSHA-256: {digest}"
        documents.append((target, caption))
    if not documents:
        rows.append("⚠️ Release 中未找到可发送的 SDJUPocket-v*.apk 正式包资产")
    chats = [channel]
    if group and group != channel:
        chats.append(group)
    deliver(token, chats, "\n".join(rows), documents)
    print(f"release notification sent to {len(chats)} chat(s) with {len(documents)} document(s)")


if __name__ == "__main__":
    mode = sys.argv[1] if len(sys.argv) > 1 else ""
    if mode == "ci-start":
        ci_start()
    elif mode == "ci-finish":
        ci_finish()
    elif mode == "release":
        release_main(sys.argv[2] if len(sys.argv) > 2 else "dist")
    else:
        raise SystemExit("usage: telegram_notify.py ci-start | ci-finish | release <dist-dir>")
