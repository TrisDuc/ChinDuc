(function () {
  var articleEl = document.querySelector("[data-news-slug]");
  if (!articleEl) return;

  var slug = articleEl.getAttribute("data-news-slug") || "";
  var apiBase = (articleEl.getAttribute("data-news-api") || "").replace(/\/+$/, "");
  if (!slug || !apiBase) return;

  var storageKey = "xscd.news.react." + slug;
  var likeBtn = articleEl.querySelector('[data-react="like"]');
  var dislikeBtn = articleEl.querySelector('[data-react="dislike"]');
  var likeCountEl = articleEl.querySelector('[data-count="like"]');
  var dislikeCountEl = articleEl.querySelector('[data-count="dislike"]');
  if (!likeBtn || !dislikeBtn) return;

  var currentVote = "";
  try {
    currentVote = localStorage.getItem(storageKey) || "";
  } catch (e) {}

  var busy = false;

  function applyUi(likes, dislikes) {
    if (typeof likes === "number" && likeCountEl) likeCountEl.textContent = String(likes);
    if (typeof dislikes === "number" && dislikeCountEl) dislikeCountEl.textContent = String(dislikes);
    likeBtn.classList.toggle("is-active", currentVote === "like");
    dislikeBtn.classList.toggle("is-active", currentVote === "dislike");
    likeBtn.setAttribute("aria-pressed", currentVote === "like" ? "true" : "false");
    dislikeBtn.setAttribute("aria-pressed", currentVote === "dislike" ? "true" : "false");
  }

  function setBusy(on) {
    busy = on;
    likeBtn.disabled = on;
    dislikeBtn.disabled = on;
  }

  applyUi();

  fetch(apiBase + "/api/news/reactions?slug=" + encodeURIComponent(slug))
    .then(function (r) { return r.ok ? r.json() : null; })
    .then(function (d) {
      if (d && typeof d.likes === "number") {
        applyUi(d.likes, d.dislikes);
      }
    })
    .catch(function () {});

  function vote(kind) {
    if (busy) return;
    var prev = currentVote;
    var next = prev === kind ? "none" : kind;
    setBusy(true);
    fetch(apiBase + "/api/news/reactions", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ slug: slug, action: next, prev: prev })
    })
      .then(function (r) { return r.ok ? r.json() : null; })
      .then(function (d) {
        if (!d) return;
        currentVote = next === "none" ? "" : next;
        try {
          if (currentVote) localStorage.setItem(storageKey, currentVote);
          else localStorage.removeItem(storageKey);
        } catch (e) {}
        applyUi(d.likes, d.dislikes);
      })
      .catch(function () {})
      .finally(function () { setBusy(false); });
  }

  likeBtn.addEventListener("click", function () { vote("like"); });
  dislikeBtn.addEventListener("click", function () { vote("dislike"); });
})();
