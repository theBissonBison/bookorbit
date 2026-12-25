// Runs before the reader, in words every browser understands, and tells the app when this phone's browser part is too old for it.
window.onerror = function (message) { window.trouble = String(message) }
window.addEventListener('load', function () {
  setTimeout(function () { if (!window.R) Host.post('error', JSON.stringify({ message: window.trouble || 'The reader did not start.' })) }, 1500)
})
