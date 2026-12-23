/*
 * Reader mode, run inside the page with evaluateJavascript.
 *
 * ReaderPage.script() pastes readability_readerable.js and readability.js (Mozilla's Readability,
 * Apache-2.0, see THIRD_PARTY_NOTICES) over the LIBRARIES marker below. Both then live inside this one
 * function, so nothing is added to the page's window, and it sets CHECK_ONLY.
 *
 * With CHECK_ONLY on, the result is true or false: does the page look like an article? That is cheap
 * enough to ask after every page load, to decide whether the menu shows "โหมดอ่าน".
 * Otherwise the result is { title, byline, siteName, excerpt, lang, dir, content, length } from Readability,
 * or null when the page is not an article. content is HTML.
 *
 * The result is a plain object and evaluateJavascript turns it into JSON itself, so a page that replaced
 * JSON.stringify changes nothing there. The page can still change what Readability sees and returns,
 * which is why the app treats every field as hostile (ReaderPage and HtmlSanitizer).
 */
(function () {
  // Each library ends with `if (typeof module === "object") module.exports = ...`. A page with a global
  // called module would get the functions handed to it, so this local one hides it.
  var module;

  /*@LIBRARIES@*/

  var checkOnly = /*@CHECK_ONLY@*/false;

  function text(value) {
    return typeof value === "string" ? value : "";
  }

  try {
    if (!document.body || !isProbablyReaderable(document)) return checkOnly ? false : null;
    if (checkOnly) return true;
    // Readability rewrites the document it reads, so it gets a copy and the page on screen stays as it is.
    var article = new Readability(document.cloneNode(true)).parse();
    if (!article || !text(article.content)) return null;
    return {
      title: text(article.title),
      byline: text(article.byline),
      siteName: text(article.siteName),
      excerpt: text(article.excerpt),
      lang: text(article.lang),
      dir: text(article.dir),
      content: article.content,
      length: typeof article.length === "number" ? article.length : 0,
    };
  } catch (e) {
    return checkOnly ? false : null;
  }
})();
