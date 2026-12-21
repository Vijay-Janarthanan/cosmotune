# Pair an Android phone with Cosmotune on LG webOS

Connect both devices to the same trusted private network. The phone scanner uses Google Play services. No Plex, YouTube or Cosmotune account is required for pairing.

## Automatic sync

1. Update both apps. On LG, open **Settings → Phone & account → Pair for auto sync**. Leave the code visible.
2. On Android, open **Settings → General → Account & sync → Pair LG TV**. You can also search Settings for **LG**. Scan the code and check that the six characters match.
3. Choose **Receive only**, **Now playing**, **Continue watching**, **Watch later**, liked music or a playlist. Select **Pair & sync**. Only available choices appear. The TV remembers one phone and the phone remembers one TV.
4. On the TV, open **My list → From phone**. On Android, TV saves join the **LG TV** playlist. Under **Account & sync → LG TV** you can sync immediately or resume the most recent unfinished video.

While both apps are open and visible, Android refreshes the selected shelf about every 30 seconds. Both sides reconnect after reopening. If the TV is offline the phone retries less frequently. The phone pauses sync when you change accounts or profiles. Pausing Video history stops sharing **Continue watching**. Renaming the selected playlist keeps the same selection.

Choose **Disconnect LG TV** on the phone to forget the device and stop sending updates. Choose **Disconnect phone** on the TV to forget its pairing and remove the shared shelf. Separately saved titles and history remain. Disconnect on both devices to switch phones, TVs or shelves. If the TV changes network address or its previous port is no longer available, pair again.

## One-time transfer

For a single transfer, choose **Pair Android phone** on the TV, scan the code and choose **Sync once** on Android. This is also the mode available in 1.0.54. Previous one-time codes cannot be reused. To enable automatic sync, pair once with **Pair for auto sync** on the updated TV and confirm it on the updated phone.

## What is shared

Only public YouTube video IDs, labels, save indicators and playback positions travel, up to 120 items per exchange. **Receive only** sends no phone videos. A selected phone shelf replaces the previous shared shelf. Removing a TV save does not delete the imported copy from the phone. Normal Cosmotune account sync settings control whether imported videos reach other signed-in devices.

Keep the QR private. It expires after two minutes or when you close the pairing screen. Automatic sync uses a separate device key, stored in encrypted preferences on Android and local app storage on webOS. Each refresh authenticates both devices with fresh challenges and uses encrypted messages. Local files, provider links, cookies and account tokens are excluded. Guest Wi-Fi, client isolation and firewalls may block pairing. Never open an internet-facing port.

[LG installation](../webos/README.md)
