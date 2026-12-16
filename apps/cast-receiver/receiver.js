/* Phase 1/2: standard CAF media protocol with Velaris branded idle UI.
 * No Jellyfin credentials, custom network endpoints or sender changes here. */
(() => {
  const preview = new URLSearchParams(location.search).get('preview') === '1';
  const fallback = () => {
    document.getElementById('preview').hidden = false;
    document.querySelector('cast-media-player').style.display = 'none';
  };
  if (preview || !window.cast?.framework) { fallback(); return; }
  try {
    const context = cast.framework.CastReceiverContext.getInstance();
    const options = new cast.framework.CastReceiverOptions();
    // Preserve Google's ordinary session shutdown behavior when senders leave.
    context.start(options);
  } catch {
    fallback();
    document.getElementById('preview-note').textContent = 'Cast Receiver konnte nicht gestartet werden.';
  }
})();
