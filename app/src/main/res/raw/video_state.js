// [width, height, playing] for a fullscreen video. Fullscreen.java asks about once a second while one is up.
// width and height are the video's own size, or 0, 0 until the page knows it. Most embedded players sit in
// another site's iframe, which hides its video from this page, so the iframe's width and height attributes
// stand in for the size, and 16:9 when it has none. playing is true when a video in this page plays; one in
// another site's iframe can't be seen, so Fullscreen also asks Android whether the app plays sound.
// Scripts.java drops these comment lines and sends the rest to the page unchanged.
(function () {
  var playing = false;
  var all = document.getElementsByTagName('video');
  for (var i = 0; i < all.length; i++) if (!all[i].paused && !all[i].ended) playing = true;
  var f = document.fullscreenElement || document.webkitFullscreenElement;
  if (!f) return [0, 0, playing];
  var v = f.tagName === 'VIDEO' ? f : f.querySelector('video');
  if (v) return [v.videoWidth, v.videoHeight, playing];
  var frame = f.tagName === 'IFRAME' ? f : f.querySelector('iframe');
  if (!frame) return [0, 0, playing];
  var w = frame.getAttribute('width'), h = frame.getAttribute('height');
  if (/^\d+$/.test(w) && /^\d+$/.test(h) && +w > 0 && +h > 0) return [+w, +h, playing];
  return [16, 9, playing];
})()
