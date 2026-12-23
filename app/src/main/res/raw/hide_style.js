// Called with the page's hide rules as CSS: one <style> per page, rewritten when its rules change, so
// removed rules disappear too.
// Scripts.java drops these comment lines and sends the rest to the page unchanged.
(function(c){var s=document.getElementById('__sbHide');if(!s){s=document.createElement('style');s.id='__sbHide';(document.head||document.documentElement).appendChild(s);}if(s.textContent!==c)s.textContent=c;})
