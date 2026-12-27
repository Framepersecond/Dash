# Keep backups, also outside this server

A backup on the same disk is lost with that disk. Dash makes local backups itself and can copy them, encrypted with your passphrase, to a folder, to S3 storage or to Google Drive. A restore test shows that a copy really works.

**The quick way:** press **Setup** at the top of any page in the panel (or *Let Dash set this up* on this goal in the Setup guide). Answer the questions, check the plan and press *Set it all up*. The steps below do the same by hand and explain the details.

## First: a local backup

On the page **Minecraft Settings** press *Backup now* in the backups card and choose a schedule (for example every 24 hours). Dash keeps the newest copies (10 unless you change *Max backups*). Local backups live in `plugins/Dash/backups`.

**ForgeDash and FabricDash:** local backups are in the `backups` folder next to the config file (`config/forgedash/` or `config/fabricdash/`).

## Then: the copies outside this server

Open **Offsite backups**. The setup guide on that page leads you through seven steps: what it is, the place, the connection, the passphrase, how often, the test and the switch. You can stop at any time and continue later. Later the guide is behind *Open the setup guide*. Only the main admin can use it.

### Which place?

| Place | Good for | You need |
| --- | --- | --- |
| Folder or NAS | A server at home with a second disk or a NAS | A path this server may write to, on another disk or machine |
| S3 storage | Most servers, also rented ones | An account at a provider. Backblaze B2 and Cloudflare R2 have 10 GB free |
| Google Drive | Everybody with a Google account | A Google account, also gmail.com. A private one has 15 GB for free, shared with Gmail and Photos |

### Folder or NAS

1. Connect the second disk, or mount the NAS on the server. On Linux `df -h` lists every mounted disk.
2. Create a folder and let the user of the server write there, for example `sudo mkdir -p /mnt/nas/dash && sudo chown minecraft /mnt/nas/dash`.
3. Enter the whole path. On Windows use the network path (`\\NAS\backups\dash`), not a drive letter.

With Docker or Pterodactyl the folder must also be mounted into the container. At most rented game servers this is not possible: use S3 storage.

### S3 storage

Create a private bucket and a key that may read and write only this bucket. Then copy these values:

| Provider | Endpoint | Region | Access key and secret key |
| --- | --- | --- | --- |
| Backblaze B2 | shown at the bucket, for example `https://s3.us-east-005.backblazeb2.com` | the middle part, `us-east-005` | *Application Keys*, *Add a New Application Key*: `keyID` and `applicationKey`. The master key does not work |
| Cloudflare R2 | `https://<account id>.r2.cloudflarestorage.com` | `auto` | *R2*, *API Tokens*, *Manage*, *Create Account API token* with *Object Read & Write* |
| Hetzner | `https://fsn1.your-objectstorage.com` (or `nbg1`, `hel1`) | `fsn1` (or `nbg1`, `hel1`) | *Security*, *S3 Credentials*, *Generate credentials*. Switch path-style off |
| AWS S3 | `https://s3.eu-central-1.amazonaws.com` | `eu-central-1` | An IAM user, *Security credentials*, *Create access key* |
| Your own (MinIO, NAS) | the address of your storage | often `us-east-1` | From your storage. Path-style usually stays on |

Every provider shows the secret key only once.

### Google Drive

There are two ways. **Sign in with Google** works with every Google account and is the right one for almost everybody.

#### Sign in with Google

You make your own small "app" at Google once. Dash then only reaches the files it made itself, in a folder *Dash backups* that it creates. It cannot see your other files. Google shows its buttons in your own language; the order is the same.

1. [Create a project](https://console.cloud.google.com/projectcreate). It costs nothing.
2. Open the [Google Drive API](https://console.cloud.google.com/apis/library/drive.googleapis.com), check that your project is chosen at the top and press *Enable*.
3. Open the [Google Auth Platform](https://console.cloud.google.com/auth/overview) and press *Get started*. App name: *Dash backups*. Choose your e-mail address, *Next*. Choose **External**, *Next*. Enter your e-mail address, *Next*. Tick the agreement, *Continue*, *Create*. Do not choose *Personal*: Google offers no client for Dash there, and it cannot be changed later. (If your project already has a sign-in page, Google skips *Get started* and shows the menu right away.)
4. Open [Branding](https://console.cloud.google.com/auth/branding). Google keeps *Publish app* locked until Branding has a home page URL, a privacy policy URL and a matching authorized domain. Enter two `https://` addresses on the same domain, add that main domain (without `https://` or subdomain) under *Authorized domains* and press *Save*.
5. Open [Audience](https://console.cloud.google.com/auth/audience), press **Publish app** and confirm. The page must say **In production**. Do not skip this: while the app is in *Testing*, Google ends the connection after 7 days and your copies stop.
6. Open [Clients](https://console.cloud.google.com/auth/clients), press *Create client*, choose the type **TVs and Limited Input devices** and press *Create*. Leave the window open: Google shows the client secret only once.
7. Paste the client ID and the client secret into the setup guide of Dash, confirm that the app is in production and press *Get my code*.
8. Dash shows a short code. Press *Open the page of Google* (or open google.com/device on your phone), enter the code, choose the account that should keep the copies and allow the access. The page in Dash goes on by itself.

The client secret and the permission are stored encrypted and never shown again. *Disconnect* gives the permission back to Google; the copies in your Drive stay there.

#### Service account (advanced, only Google Workspace)

Dash signs in with a technical account. Google gives it no storage of its own, so it can only store files in a **shared drive**. Shared drives are part of Google Workspace (for example Business Standard), not of private accounts.

1. [Create a project](https://console.cloud.google.com/projectcreate) in Google Cloud.
2. Open the [Google Drive API](https://console.cloud.google.com/apis/library/drive.googleapis.com) and press *Enable*.
3. [Create a service account](https://console.cloud.google.com/iam-admin/serviceaccounts/create): type a name, press *Create and continue*, then *Done*.
4. Press its address in the [list](https://console.cloud.google.com/iam-admin/serviceaccounts), open *Keys*, *Add key*, *Create new key*, *JSON*, *Create*. The browser saves a `.json` file. If Google refuses: newer organisations block keys, and an administrator must first allow them (`iam.disableServiceAccountKeyCreation`).
5. In the setup guide of Dash choose that file. Dash shows the address of the service account.
6. In [Google Drive](https://drive.google.com/) choose *Shared drives*, *New*, type a name and press *Create*.
7. Press *Manage members*, paste the address, choose the role *Manager* and press *Send*. Only a Manager may delete old copies for good. Dash may use everything this account can reach, so share nothing else with it.
8. Create a folder in the shared drive, open it, copy the whole address from the browser and paste it into Dash.

Always run the connection test afterwards.

### Passphrase

Copies are encrypted before they leave this machine. Choose a passphrase and keep it in a password manager or on paper, not only on this server: without it nobody can open a copy, not even you.

### How often

*After every backup* and *keep 7 copies* suit most servers. Switch the weekly test on as well: Dash then downloads the newest copy, decrypts it and checks it. A backup nobody tested is a hope, not a backup.

## It does not work

- **The connection test fails.** Dash tells you below the result what to do, with the technical message.
- **Google has ended the connection.** Press *Connect again* on the page Offsite backups. The backups wait and are sent afterwards. If it ends after 7 days, the app is still in *Testing*: press *Publish app* at Google first. Google also ends it when you remove the access in your Google account, or when it was not used for six months.
- **Google does not find the folder** (service account). Share the shared drive with the address of the service account, role *Manager*, and copy the address of the folder again.
- **Google says that the storage quota is exceeded.** Your Google Drive is full: make room, empty the bin of Google Drive or keep fewer copies. With a service account the folder must be in a shared drive.
- **S3 refuses the keys.** Create a new key pair, check that it may read and write the bucket, and check the clock of the server.
- **The bucket lives in another region.** Copy endpoint and region exactly as the provider shows them.
- **No backup is created.** Check the schedule on **Minecraft Settings** (*Off* means only manual) and that the disk has room.
- **A copy cannot be opened.** The passphrase must be exactly the one you confirmed. The page **Offsite backups** has a small program to download (`Decrypt.java`) that opens a copy without the panel.
