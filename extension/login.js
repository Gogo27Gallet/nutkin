// Le même écran de connexion dans la fenêtre de l'extension et dans la bibliothèque.
globalThis.showLogin = async (box, say, done) => {
  const N = globalThis.Nutkin;
  const make = (tag, props) => Object.assign(document.createElement(tag), props);
  const run = async (button, work) => {
    button.disabled = true; say("");
    try { await work(); } catch (e) { say(e.message); }
    button.disabled = false;
  };
  const email = make("input", { type: "email", id: "email", placeholder: N.tr("ton@email.com", "you@email.com") });
  const send = make("button", { id: "send", textContent: N.tr("Recevoir un code par e-mail", "Get a code by email") });
  const code = make("input", { id: "code", inputMode: "numeric", placeholder: N.tr("Code reçu", "Your code"), className: "hidden" });
  const verify = make("button", { id: "verify", textContent: N.tr("Se connecter", "Sign in"), className: "primary hidden" });
  send.onclick = () => run(send, async () => {
    await N.sendCode(email.value.trim());
    code.classList.remove("hidden"); verify.classList.remove("hidden"); say(N.tr("Code envoyé. Regarde tes mails.", "Code sent. Check your email."));
  });
  verify.onclick = () => run(verify, async () => {
    try { await N.verify(email.value.trim(), code.value.trim()); }
    catch (e) { throw e.status === 403 ? new Error(N.tr("Code incorrect ou expiré.", "Wrong or expired code.")) : e; }
    done();
  });
  box.replaceChildren(email, send, code, verify);
  box.classList.remove("hidden");
  const enabled = await N.providers().catch(() => []);
  for (const [name, label] of [["google", "Google"], ["apple", "Apple"]]) {
    if (!enabled.includes(name)) continue;
    const b = make("button", { id: name, textContent: N.tr("Continuer avec ", "Continue with ") + label });
    b.onclick = () => run(b, async () => { await N.signInWith(name); done(); });
    box.prepend(b);
  }
};
