# Keep backups, also outside this server

A backup on the same disk is lost with that disk. Dash makes local backups itself and can copy them, encrypted with your passphrase, to a folder, an S3 bucket or Google Drive. A restore test shows that a copy really works.

## Steps

1. **Make a first local backup.** On the page **Minecraft Settings** press *Backup now* in the backups card and choose a schedule (for example every 24 hours). Dash keeps the newest copies (10 unless you change *Max backups*). Local backups live in `plugins/Dash/backups`.
2. **Choose where the copy goes.** On the page **Offsite backups** choose a folder, S3 or Google Drive (`features.offsite.target`). Only the main admin can save the settings.
3. **Set and confirm the passphrase.** Copies are encrypted before they leave this machine. Choose a passphrase and write it down: without it nobody can open a copy, not even you.
4. **Switch offsite backups on.** After the target and passphrase are ready, switch the feature on (`features.offsite.enabled`) and press *Upload newest backup now* once.
5. **Prove that a copy can be restored.** Press *Test now* in the restore test: Dash downloads a copy, decrypts and checks it. A backup nobody tested is a hope, not a backup.

**ForgeDash and FabricDash:** local backups are in the `backups` folder next to the config file (`config/forgedash/` or `config/fabricdash/`).

## It does not work

- **"Check target" fails.** For a folder: the path must exist and Dash must be allowed to write there. For S3: endpoint, bucket and keys; for local S3 servers keep path-style on.
- **No backup is created.** Check the schedule on **Minecraft Settings** (*Off* means only manual) and that the disk has room.
- **A copy cannot be opened.** The passphrase must be exactly the one you confirmed. The page **Offsite backups** has a decrypt tool that runs in your browser.
