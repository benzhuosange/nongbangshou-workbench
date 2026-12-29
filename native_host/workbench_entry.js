/* Append to app-view.js only. Target: v0.3.2 pages/work/index (scope 693dd1d9). */
(function () {
  "use strict";

  var SCOPE = "data-v-693dd1d9";
  var ENTRY = "data-nbs-plugin-entry";
  var ACTIVITY = "com.nongbang.plugins.PluginCenterActivity";
  var SCHEME = "nbsplugin://open";
  var observer = null;

  function openByScheme() {
    try {
      if (window.plus && plus.runtime && plus.runtime.openURL) {
        plus.runtime.openURL(SCHEME);
        return;
      }
    } catch (_) {}
    window.location.href = SCHEME;
  }

  function openPluginCenter() {
    try {
      if (window.plus && plus.android) {
        var main = plus.android.runtimeMainActivity();
        var Intent = plus.android.importClass("android.content.Intent");
        var intent = new Intent();
        intent.setClassName(main.getPackageName(), ACTIVITY);
        main.startActivity(intent);
        return;
      }
    } catch (_) {}
    openByScheme();
  }

  function node(tag, className, text) {
    var el = document.createElement(tag);
    el.className = className;
    el.setAttribute(SCOPE, "");
    if (text) el.textContent = text;
    return el;
  }

  function makeEntry() {
    var section = node("div", "module-section");
    section.setAttribute(ENTRY, "1");

    var title = node("div", "module-title");
    title.appendChild(node("div", "title-line"));
    title.appendChild(node("span", "title-text", "扩展功能"));
    section.appendChild(title);

    var grid = node("div", "grid-container");
    var row = node("div", "grid-row");
    var item = node("div", "grid-item");
    var content = node("div", "item-content");
    var icon = node("img", "item-icon");
    icon.alt = "";
    icon.draggable = false;
    icon.src = "data:image/svg+xml;charset=utf-8," + encodeURIComponent(
      '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 48 48">' +
      '<rect width="48" height="48" rx="12" fill="#ff8933"/>' +
      '<path d="M14 14h8v8h-8zm12 0h8v8h-8zM14 26h8v8h-8zm12 0h8v8h-8z" fill="#fff"/>' +
      '<path d="M24 10v28M10 24h28" stroke="#ff8933" stroke-width="2"/>' +
      '</svg>'
    );

    item.setAttribute("role", "button");
    item.setAttribute("aria-label", "扩展插件");
    item.addEventListener("click", function (event) {
      event.preventDefault();
      event.stopPropagation();
      openPluginCenter();
    }, false);

    content.appendChild(icon);
    content.appendChild(node("span", "item-text", "扩展插件"));
    item.appendChild(content);
    row.appendChild(item);
    grid.appendChild(row);
    section.appendChild(grid);
    return section;
  }

  function ensureEntry() {
    var roots = document.querySelectorAll(".work-container[data-v-693dd1d9]");
    for (var i = 0; i < roots.length; i++) {
      var old = roots[i].querySelectorAll("[" + ENTRY + "]");
      if (old.length) {
        for (var j = 1; j < old.length; j++) old[j].parentNode.removeChild(old[j]);
        continue;
      }
      roots[i].appendChild(makeEntry());
    }
  }

  function start() {
    ensureEntry();
    if (observer || !document.body || !window.MutationObserver) return;
    observer = new MutationObserver(ensureEntry);
    observer.observe(document.body, { childList: true, subtree: true });
  }

  if (document.readyState === "loading") {
    document.addEventListener("DOMContentLoaded", start, false);
  } else {
    start();
  }
  window.addEventListener("pageshow", ensureEntry, false);
  document.addEventListener("visibilitychange", ensureEntry, false);
})();
