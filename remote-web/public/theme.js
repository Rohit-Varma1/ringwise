// Appearance (2026-12-01). Loaded in <head> before the page draws, so a saved theme shows from the
// first frame. Each browser keeps its own choice; changing it only sets attributes on <html>, so
// nothing on the page is redrawn (a typed alarm, an open question or an Undo stay as they are), and
// nothing is sent to the phone.
(() => {
  const KEY = "ringwise-theme";
  const THEMES = [
    { id: "classic", name: "Classic", bar: "#06070B" },
    // Enamel is built (style.css) but not offered: Rohit did not mark it for the live page (2026-12-01).
    { id: "graphite", name: "Graphite", bar: "#1B1C1E" },
    { id: "dusk", name: "Dusk", bar: "#1C1C36" },
    { id: "dusk-sans", name: "Dusk sans", bar: "#1C1C36", theme: "dusk", variant: "sans" },
  ];
  const find = (id) => THEMES.find((t) => t.id === id) || THEMES[0];
  const read = () => { try { return find(localStorage.getItem(KEY)); } catch { return THEMES[0]; } };
  let current = read();

  function apply(theme) {
    current = theme;
    const root = document.documentElement;
    if (theme.id === "classic") { root.removeAttribute("data-theme"); root.removeAttribute("data-variant"); }
    else {
      root.setAttribute("data-theme", theme.theme || theme.id);
      if (theme.variant) root.setAttribute("data-variant", theme.variant); else root.removeAttribute("data-variant");
    }
    document.querySelector('meta[name="theme-color"]')?.setAttribute("content", theme.bar);
    for (const b of document.querySelectorAll("[data-theme-pick]")) {
      b.setAttribute("aria-checked", String(b.dataset.themePick === theme.id));
    }
  }

  function pick(id) {
    const theme = find(id);
    try { if (theme.id === "classic") localStorage.removeItem(KEY); else localStorage.setItem(KEY, theme.id); } catch {}
    apply(theme);
  }

  apply(current);
  // Another tab of this page changed it: follow.
  addEventListener("storage", (event) => { if (event.key === KEY || event.key === null) apply(read()); });
  document.addEventListener("DOMContentLoaded", () => {
    const list = document.getElementById("themes");
    if (!list) return;
    list.innerHTML = THEMES.map((t) => `<button type="button" role="radio" data-theme-pick="${t.id}" aria-checked="false"><span class="swatch sw-${t.id}" aria-hidden="true"></span>${t.name}</button>`).join("");
    // Stays open while trying themes; the page's own handler closes the menu on clicks elsewhere.
    list.addEventListener("click", (event) => {
      event.stopPropagation();
      const button = event.target.closest("[data-theme-pick]");
      if (button) pick(button.dataset.themePick);
    });
    apply(current);
  });
  window.ringwiseTheme = { list: THEMES.map((t) => t.id), get current() { return current.id; }, pick };
})();
