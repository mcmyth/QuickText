# QuickText

[简体中文](README.md) · English

QuickText is an Android app for quickly filling text fields with saved phrases. Keep frequently used replies, addresses, and templates on hand. Tap the handle at the edge of the screen to open the floating panel and insert a phrase into the current field.

## Screenshots

<table>
<tr><td align="center">Phrase list</td><td align="center">New phrase</td><td align="center">Settings</td><td align="center">Floating panel</td></tr>
<tr>
<td><img src="docs/screenshots/home.png" width="260" alt="Phrase list"></td>
<td><img src="docs/screenshots/editor.png" width="260" alt="New phrase editor"></td>
<td><img src="docs/screenshots/settings.png" width="260" alt="Settings"></td>
<td><img src="docs/screenshots/panel.png" width="260" alt="Floating panel open above the keyboard"></td>
</tr>
</table>

The screenshots show the Chinese interface with sample data. The floating panel was captured with LSPosed enabled.

## Features

- Save, edit, search, and organize phrases. Drag to reorder them or select multiple entries for batch actions.
- Tap the edge handle or swipe it inward to open the panel. Select a phrase to insert it.
- Touch and hold the handle to move it. You can also show it only while the keyboard is open.
- In LSPosed mode, browse and insert items from your clipboard history.
- Export and import backups to keep your phrases or move them to another device.

## Requirements

- Android 9 or later.
- Accessibility mode requires the **QuickText Autofill** accessibility service.
- LSPosed mode requires an LSPosed installation that supports API 102.
- The independent floating panel requires permission to display over other apps.

## Getting started

1. Install QuickText and choose a fill mode in **Settings**.
2. For **Accessibility**, enable **QuickText Autofill** in Android’s accessibility settings.
3. For **LSPosed**, enable QuickText in LSPosed and select **System Framework** as its scope. Follow QuickText’s status instructions, allow it to display over other apps, and start the floating panel. Restart the device if prompted.
4. In **Phrases**, tap **New phrase**, enter the text, and save.
5. Focus a text field in another app, open the panel using the edge handle, and choose a phrase.

Tap a saved phrase to edit it. Search by title or content, tap the gear beside the category list to manage categories, or touch and hold a phrase to select multiple entries.

In **Settings → App language**, choose Simplified Chinese, English, or Follow system. On Android 13 and later, you can also change the language in Android’s app language settings.

## Data and privacy

Phrases stay on your device. QuickText requires no account or network connection. Use **Settings → Backup** to export or import a backup file. Imports keep existing data and skip duplicate phrases. Backups exclude clipboard history.

In LSPosed mode, clipboard history can capture plain text copied from other apps. QuickText skips content marked sensitive, but unmarked passwords or verification codes can still be recorded. Avoid using LSPosed mode in sensitive fields such as password, verification code, and banking fields.

## Troubleshooting

- **No edge handle** — Check the edge handle setting, permissions, and fill mode status. If the handle only appears with the keyboard, tap a text field first.
- **Text does not fill** — Focus the target field and check the service status in QuickText. Some custom text fields may be incompatible.
- **LSPosed module unavailable** — Make sure QuickText is enabled in LSPosed and **System Framework** is in its scope. Follow the app’s instructions to re-enable the module or restart the device.
- **No clipboard history** — Check that the LSPosed module is working and copy plain text. Images, empty text, and content marked sensitive are skipped.
