# Protect your account (2FA, passkey)

A second proof at sign-in, so a stolen password alone is not enough. This is worth doing for anyone with access to the console, the files or bans. You can use an authenticator app, a passkey (fingerprint, face or security key), or both, and keep one-time recovery codes for the day you lose the phone.

## Steps

1. **Add an authenticator app.** On the page **Security** press *Set up an authenticator app*, scan the QR code with an app such as Google Authenticator or Aegis and type the six digits it shows.
2. **Add a passkey.** A passkey signs you in with your device unlock. It needs a secure address (HTTPS or `localhost`), so set up HTTPS first when the panel is open to the internet (see [Make the panel reachable from outside](reverse-proxy.md)).
3. **Keep your recovery codes.** After you add a method Dash shows recovery codes once. Store them somewhere safe; each works one time.
4. **Ask the whole team to do the same.** The main admin can require a second factor for everyone on the same page, in the policy form.

## It does not work

- **The code from the app is refused.** Almost always the clock: the phone and the server need the right time. Set both to automatic time.
- **The passkey button does nothing.** Browsers only allow passkeys on HTTPS or on `localhost`. Open the panel through your HTTPS address.
- **Locked out.** Use a recovery code. If you have none, the main admin can reset your second factor on the page **Security**, or in the console.
