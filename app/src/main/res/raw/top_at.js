// top_check for a WebView without document-start scripts, called as (x, y) on each finger-down.
// Scripts.java drops these comment lines and sends the rest to the page unchanged.
(function(x,y){for(var e=document.elementFromPoint(x,y);e;e=e.parentElement)if(e.scrollTop>0)return false;var s=document.scrollingElement;return !s||s.scrollTop<=0;})
