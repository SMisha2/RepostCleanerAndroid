---
permalink: /privacy-policy/
---

# Repost Cleaner — Privacy Policy

**Effective date: 1 December 2026**

This Privacy Policy explains how the Repost Cleaner Android application (the “App”) handles information when you use it.

## 1. Summary

Repost Cleaner is designed to operate on your Android device. The project does not operate an account system or its own application backend. The App stores its working queue and scan progress locally and sends requests directly to TikTok through an embedded TikTok web session.

TikTok is a separate service. When you sign in or use TikTok through the App, TikTok may collect and process information under TikTok's own privacy policy.

## 2. Information handled by the App

Depending on how you use the App, it may handle:

- **TikTok web-session data:** cookies and other web storage maintained by Android WebView so that you remain signed in. These are stored in the App's local WebView data area.
- **Account identification:** TikTok profile identifiers used to check that the account being scanned is the account selected for cleanup.
- **Repost information:** item/video identifiers, creator information, descriptions, links, scan cursors, and processing statuses returned by TikTok.
- **Operational state:** cleanup queue, progress, timestamps, and cursor history stored in the App's local SQLite database.
- **Network and diagnostic responses:** HTTP status codes and response information needed to continue, pause, or diagnose a request.

The App does not need your TikTok password to be stored in its own database. Do not share your password, cookies, session identifiers, or authentication tokens with anyone.

## 3. How information is used

The App uses this information only to:
- maintain your signed-in TikTok web session on the device;
- identify the TikTok account currently open and prevent cleanup against a different account;
- display and store the repost list and cleanup queue;
- send repost-list and repost-removal requests to TikTok;
- preserve progress and recover safely after interruptions;
- show errors and operational status.

## 4. Where information is stored and disclosed

The cleanup database and WebView session data are stored locally in the App's private Android storage. The project does not provide a developer-operated server to which the App uploads its repost queue, session cookies, or password.

When you use the App, requests and related information are sent directly to TikTok (including its website and service endpoints) so that TikTok can authenticate you, return your repost list, and process your actions. TikTok's handling of that information is governed by TikTok's own privacy policy and terms.

Your device and Android system may create their own system logs or backups according to your device settings. The App cannot control third-party system-level processing.

## 5. Retention and deletion

Local session data and cleanup records remain on your device until they are cleared by the App or removed by clearing the App's storage or uninstalling the App. Uninstalling or clearing storage may sign you out and permanently remove locally saved cleanup progress.

TikTok may retain information about your account and actions under its own policies. Removing local App data does not delete information held by TikTok.

## 6. Permissions and background work

The App requires network access to communicate with TikTok. While a cleanup task is running, Android may display a foreground-service notification and the App may hold a partial wake lock to keep the task active. These functions support background processing and can affect battery usage.

## 7. Children's privacy

The App is not intended for children who are not permitted to use TikTok or otherwise lack legal capacity to agree to these terms. The App does not knowingly collect personal information from children through a developer-operated service.

## 8. Security

The App is designed to keep its working data within Android's private application storage and to use the existing WebView session for TikTok requests. No method of storage or transmission is completely secure. Keep your device protected, do not share it with untrusted people, and never publish session cookies or authentication tokens.

## 9. Third-party services

TikTok is an independent third-party service. Review TikTok's current privacy policy for information about its processing, retention, and privacy choices. Repost Cleaner is not affiliated with TikTok or ByteDance.

## 10. Changes to this Policy

This Policy may be updated when the App's functionality or applicable requirements change. The effective date at the top indicates the latest version.

## 11. Contact

For privacy questions or requests relating to the App, use the contact or issue facility on the project's public repository:

https://github.com/SMisha2/RepostCleanerAndroid

Do not submit passwords, TikTok session cookies, authentication tokens, or sensitive personal information in public issues.
