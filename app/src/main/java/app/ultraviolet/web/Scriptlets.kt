package app.ultraviolet.web

/**
 * Built-in scriptlets with uBlock Origin's names and arguments, written for this app (not uBO's code): enough for the
 * usual Twitch rules. Anything else comes from a resource list the user adds (UserScripts).
 * - `no-fetch-if, <needle>`: fetch() calls whose URL (or `prop:value` pairs, space-separated) match get an empty 200.
 * - `no-xhr-if, <needle>`: the same for XMLHttpRequest.
 * - `set-constant, <path>, <value>`: a.b.c is pinned to true/false/null/undefined/noopFunc/trueFunc/falseFunc/''/a number.
 * - `abort-on-property-read, <path>`: reading a.b.c throws.
 * A needle in slashes is a regular expression, otherwise plain text.
 */
object Scriptlets {
    val NAMES = setOf("no-fetch-if", "no-xhr-if", "set-constant", "set", "abort-on-property-read", "aopr")

    fun code(name: String, args: List<String>): String? = when (name.removeSuffix(".js")) {
        "no-fetch-if" -> noFetchIf(args.getOrElse(0) { "" })
        "no-xhr-if" -> noXhrIf(args.getOrElse(0) { "" })
        "set-constant", "set" -> args.getOrNull(0)?.let { setConstant(it, args.getOrElse(1) { "undefined" }) }
        "abort-on-property-read", "aopr" -> args.getOrNull(0)?.let(::abortOnRead)
        else -> null
    }

    /** A JavaScript string literal for [s]. */
    internal fun js(s: String): String = buildString {
        append('"')
        s.forEach { c ->
            when (c) {
                '\\' -> append("\\\\"); '"' -> append("\\\""); '\n' -> append("\\n"); '\r' -> append("\\r")
                '<' -> append("\\u003c")
                else -> append(c)
            }
        }
        append('"')
    }

    private const val MATCHER = """
        function uvMatcher(needle) {
          if (needle === '' || needle === '*') return function () { return true; };
          var m = /^\/(.+)\/([gimsuy]*)$/.exec(needle);
          if (m) { var re = new RegExp(m[1], m[2]); return function (s) { return re.test(s); }; }
          return function (s) { return String(s).indexOf(needle) !== -1; };
        }
    """

    private fun noFetchIf(needle: String) = """
        (function () {
          $MATCHER
          var parts = ${js(needle)}.split(/\s+/).filter(Boolean);
          var tests = parts.map(function (p) {
            var i = p.indexOf(':'), prop = i > 0 && !/^https?:/.test(p);
            return { key: prop ? p.slice(0, i) : 'url', test: uvMatcher(prop ? p.slice(i + 1) : p) };
          });
          if (tests.length === 0) tests = [{ key: 'url', test: uvMatcher('') }];
          var real = window.fetch;
          window.fetch = new Proxy(real, { apply: function (target, self, args) {
            var input = args[0], init = args[1] || {};
            var props = { url: typeof input === 'string' ? input : (input && input.url) || String(input), method: init.method || (input && input.method) || 'GET', body: init.body };
            if (tests.every(function (t) { return t.test(props[t.key] === undefined ? '' : props[t.key]); })) {
              return Promise.resolve(new Response('', { status: 200, statusText: 'OK' }));
            }
            return Reflect.apply(target, self, args);
          } });
        })();
    """.trimIndent()

    private fun noXhrIf(needle: String) = """
        (function () {
          $MATCHER
          var test = uvMatcher(${js(needle)});
          var open = XMLHttpRequest.prototype.open, send = XMLHttpRequest.prototype.send;
          XMLHttpRequest.prototype.open = function (method, url) { this.__uvBlocked = test(String(url)); return open.apply(this, arguments); };
          XMLHttpRequest.prototype.send = function () {
            if (!this.__uvBlocked) return send.apply(this, arguments);
            var xhr = this;
            Object.defineProperty(xhr, 'readyState', { value: 4 });
            Object.defineProperty(xhr, 'status', { value: 200 });
            Object.defineProperty(xhr, 'responseText', { value: '' });
            Object.defineProperty(xhr, 'response', { value: '' });
            setTimeout(function () { xhr.dispatchEvent(new Event('readystatechange')); xhr.dispatchEvent(new Event('load')); xhr.dispatchEvent(new Event('loadend')); }, 1);
          };
        })();
    """.trimIndent()

    private fun valueOf(v: String): String = when (v) {
        "true", "false", "null", "undefined" -> v
        "noopFunc" -> "function () {}"
        "trueFunc" -> "function () { return true; }"
        "falseFunc" -> "function () { return false; }"
        "''", "\"\"", "emptyStr" -> "''"
        "emptyArr" -> "[]"
        "emptyObj" -> "{}"
        else -> v.toDoubleOrNull()?.let { v } ?: "undefined"
    }

    private fun setConstant(path: String, value: String) = """
        (function () {
          var path = ${js(path)}.split('.'), value = ${valueOf(value)};
          function pin(owner, i) {
            var key = path[i];
            if (i === path.length - 1) {
              try { Object.defineProperty(owner, key, { get: function () { return value; }, set: function () {}, configurable: false }); } catch (e) {}
              return;
            }
            var inner = owner[key];
            if (inner !== undefined && inner !== null) { pin(inner, i + 1); return; }
            try {
              Object.defineProperty(owner, key, { configurable: true, get: function () { return inner; }, set: function (v) {
                inner = v; if (v !== null && typeof v === 'object') pin(v, i + 1);
              } });
            } catch (e) {}
          }
          pin(window, 0);
        })();
    """.trimIndent()

    private fun abortOnRead(path: String) = """
        (function () {
          var path = ${js(path)}.split('.'), owner = window;
          for (var i = 0; i < path.length - 1; i++) { owner = owner[path[i]]; if (owner === undefined || owner === null) return; }
          var key = path[path.length - 1];
          try { Object.defineProperty(owner, key, { get: function () { throw new ReferenceError('blocked'); }, set: function () {} }); } catch (e) {}
        })();
    """.trimIndent()
}
