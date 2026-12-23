// Installed before any page script runs, so it keeps the browser's own functions even if the page swaps
// them out later: a page that replaced elementFromPoint or URL could otherwise name any site it liked as the
// one under the finger. __sbFinger(x, y), in CSS pixels, gives what a tap there could open, one URL per
// line: the link under the finger, or where the form around the button or field under it sends (a field
// counts, since Enter on the keyboard sends its form). It reads the main document only; a link inside an
// iframe comes from Fingers.noteFingerLink.
// Scripts.java drops these comment lines and sends the rest to the page unchanged.
(function(){var c=Function.prototype.call,g=function(o,p){return c.bind(Object.getOwnPropertyDescriptor(o,p).get);},efp=c.bind(Document.prototype.elementFromPoint),cl=c.bind(Element.prototype.closest),ga=c.bind(Element.prototype.getAttribute),ha=c.bind(Element.prototype.hasAttribute),tag=g(Element.prototype,'tagName'),base=g(Node.prototype,'baseURI'),href=g(URL.prototype,'href'),bf=g(HTMLButtonElement.prototype,'form'),inf=g(HTMLInputElement.prototype,'form'),U=URL;function at(n,a){try{return href(new U(ga(n,a)||'',base(document)))+'\n';}catch(x){return '';}}Object.defineProperty(window,'__sbFinger',{value:function(x,y){var r='';try{var e=efp(document,x,y);if(!e)return r;var a=cl(e,'a[href],area[href]');if(a)r+=at(a,'href');var b=cl(e,'button,input'),f=cl(e,'form')||(b?(tag(b)==='BUTTON'?bf(b):inf(b)):null);if(b&&ha(b,'formaction'))r+=at(b,'formaction');if(f)r+=at(f,'action');}catch(x){}return r;}});})();
