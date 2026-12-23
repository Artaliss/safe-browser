// The menu's version of uncover_auto: drops every big fixed layer and unlocks scrolling. Returns how many
// layers it removed.
// Scripts.java drops these comment lines and sends the rest to the page unchanged.
(function(){var w=innerWidth,h=innerHeight,c=0;document.querySelectorAll('body *').forEach(function(e){var s=getComputedStyle(e);if(s.position!=='fixed'&&s.position!=='sticky')return;var r=e.getBoundingClientRect();if(r.width*r.height>w*h*.3){e.remove();c++;}});document.body.style.overflow=document.documentElement.style.overflow='auto';return c;})()
