// Called as (x, y) on a long-press that found no link or image: true when what lies there may be an ad
// worth offering to hide (an iframe, a picture, a video, or a box with no text of its own).
// Scripts.java drops these comment lines and sends the rest to the page unchanged.
(function(x,y){var e=document.elementFromPoint(x,y);if(!e)return false;if(/^(IFRAME|INS|VIDEO|IMG|CANVAS)$/.test(e.tagName))return true;return ![].some.call(e.childNodes,function(n){return n.nodeType===3&&n.textContent.trim();});})
