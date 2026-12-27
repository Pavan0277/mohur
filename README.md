# Mohur

An iPhone app that turns your bank's text messages into a clear picture of your spending. You pay, the bank texts you, and the payment is in Mohur a moment later. Made for Indian banks and UPI.

![Mohur's welcome, spending, payments and accounts screens, with made-up payments](docs/screens.png)

- **Adds payments by itself.** A shortcut passes each new bank text to Mohur, even when the app is closed.
- **Skips the noise.** Offers, one-time codes, scams and texts from senders you haven't allowed are left out.
- **Shows what's left for today.** Set a monthly limit, for all accounts or just one, and see it on Home and in the widget.
- **Handles split bills.** When a friend pays you back by UPI, only your own part counts as spending.
- **Stays on your iPhone.** Mohur has no server, no account and no code that sends anything online. If iCloud Backup is on, your iPhone's own backup can include it, like any other app.

## Before you start

Mohur isn't on the App Store, so you build it yourself. You need:

- a Mac with Xcode 27
- an iPhone with iOS 27 or later, and a cable
- an Apple Account, the same one on both. A free one is enough

With a free account the app opens for **7 days**. After that, run it from Xcode again and your payments are still there. Don't delete the app from the iPhone: the payments are stored only in it, and there is no backup yet.

Just want a look? Open the project in Xcode, choose an iPhone simulator, press Run, then tap **Try it with made-up payments**. That needs no Apple Account.

## Install it on your iPhone

**1. Get the code**

```bash
git clone https://github.com/Pavan0277/mohur.git
cd mohur
```

**2. Add your Apple Account to Xcode**

Open Xcode, go to **Settings → Apple Accounts**, click **+** and sign in. Then find your team ID:

```bash
defaults read com.apple.dt.Xcode IDEProvisioningTeamByIdentifier | grep teamID
```

If nothing is printed, select your account in that same window, open **Manage Certificates**, add an **Apple Development** certificate and try again.

**3. Put your team ID in `App.xcconfig`**

It's the `DEVELOPMENT_TEAM` line near the top. Nothing else in that file has to change.

**4. Add your bank**

Mohur only accepts banks on its list, which starts with BCCB and ICICI. Open a text from your bank and look at the sender: in `AD-HDFCBK-S` the code is `HDFCBK`. Add yours in `PaisaCore/Sources/PaisaCore/Banks.swift`:

```swift
public static let banks: Set<String> = ["BCCBNK", "ICICIT", "HDFCBK"]
```

Mohur knows the names of about 30 Indian banks. Another bank works too if its texts are worded in the usual way.

**5. Make the two shortcuts**

```bash
python3 tools/make-shortcuts.py
```

They are signed with your own Apple Account, so they only work on your devices and aren't part of this repo.

**6. Run it**

Open `Paisa.xcodeproj`, connect the iPhone, choose it at the top and press **Run**. The first time, the iPhone asks for two things:

- **Settings → Privacy & Security → Developer Mode**: turn it on and restart
- **Settings → General → VPN & Device Management**: trust your own account

## Set it up

1. In Mohur, tap **Bring in my messages**, read what it can see and tap **Allow and continue**.
2. Tap **Get the live shortcut**, choose **Shortcuts** and add it.
3. In **Shortcuts → Automation**, check that all six automations are on.

If Shortcuts refuses to add it, turn on **Settings → Apps → Shortcuts → Private Sharing**.

After your next payment, look in **Mohur → gear → What arrived**. It should say **Saved**.

**Older payments:** the import shortcut on the same screen brings in what your iPhone's search can find. In practice that means the last two or three months. It misses most older texts.

## Good to know

- Mohur can only see payments your bank texts you about. Add the rest with **+**.
- The project was first called Paisa, so you'll see that name in folders and code.
- `PaisaSync` is an optional Mac tool that fills Mohur from the Mac's own copy of your messages. It needs Full Disk Access, and you don't need it for the steps above.

## Run the tests

```bash
(cd PaisaCore && swift test)
(cd PaisaSync && swift test)
```

If you added a bank in step 4, a few tests can fail, because they check that senders outside the original list are ignored.

## Licence

[MIT](LICENSE). Use it, change it and share it, as long as you keep the copyright line. If you add your bank, a pull request is welcome.
