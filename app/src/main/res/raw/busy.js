// true when sleep would lose something: text the user changed in a field (search boxes don't count), a
// focused editor with text in it, or a video or sound, not muted, that has started and not ended. A page
// that fills a field from a script looks the same as typing, so such a page may be kept for nothing.
// Scripts in iframes aren't asked, so a video in an embedded player doesn't count.
// Scripts.java drops these comment lines and sends the rest to the page unchanged.
(function(){var f=[].some.call(document.querySelectorAll('input,textarea'),function(e){if(e.type==='search'||e.getAttribute('role')==='combobox'||/^(hidden|button|submit|reset|image|checkbox|radio|range|color|file)$/.test(e.type))return false;return e.value.trim()!==''&&e.value!==e.defaultValue;});var a=document.activeElement;if(a&&a.isContentEditable&&(a.innerText||'').trim())f=true;return f||[].some.call(document.querySelectorAll('video,audio'),function(m){return m.currentTime>0&&!m.ended&&!m.muted;});})()
