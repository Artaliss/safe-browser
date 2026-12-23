// The download="" name of a link on the page that points at url, or "" when there is none. Called as (url) for a
// file a page made itself (see Downloads.fromPage), since WebView doesn't pass that name on.
// Scripts.java drops these comment lines and sends the rest to the page unchanged.
(function(u){try{var a=document.querySelectorAll('a[download]');for(var i=0;i<a.length;i++)if(a[i].href===u)return String(a[i].download);}catch(x){}return '';})
