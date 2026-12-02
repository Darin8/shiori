/*
 * ttu-css.js: ッツ Ebook Reader's book-stylesheet formatter (apps/web/src/lib/functions/book-data-loader/
 * format-style-sheet.ts and lib/functions/css-parser, github.com/ttu-ttu/ebook-reader at e7ec1d2), bundled unchanged
 * with esbuild. Exposes TtuCss.formatBookCss(css, parentSelector).
 *
 * ッツ Ebook Reader: BSD 3-Clause License, Copyright (c) 2024-2026, ッツ Reader Authors. All rights reserved.
 * Redistribution and use in source and binary forms, with or without modification, are permitted provided that the
 * following conditions are met: (1) Redistributions of source code must retain the above copyright notice, this list
 * of conditions and the following disclaimer. (2) Redistributions in binary form must reproduce the above copyright
 * notice, this list of conditions and the following disclaimer in the documentation and/or other materials provided
 * with the distribution. (3) Neither the name of the copyright holder nor the names of its contributors may be used to
 * endorse or promote products derived from this software without specific prior written permission.
 * THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS" AND ANY EXPRESS OR IMPLIED WARRANTIES,
 * INCLUDING, BUT NOT LIMITED TO, THE IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE ARE
 * DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT HOLDER OR CONTRIBUTORS BE LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL,
 * SPECIAL, EXEMPLARY, OR CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF SUBSTITUTE GOODS OR
 * SERVICES; LOSS OF USE, DATA, OR PROFITS; OR BUSINESS INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY OF LIABILITY,
 * WHETHER IN CONTRACT, STRICT LIABILITY, OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE
 * OF THIS SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
 *
 * balanced-match 3.0.1: MIT License, Copyright (c) 2013 Julian Gruber.
 */
var TtuCss = (() => {
  var __defProp = Object.defineProperty;
  var __getOwnPropDesc = Object.getOwnPropertyDescriptor;
  var __getOwnPropNames = Object.getOwnPropertyNames;
  var __hasOwnProp = Object.prototype.hasOwnProperty;
  var __defNormalProp = (obj, key, value) => key in obj ? __defProp(obj, key, { enumerable: true, configurable: true, writable: true, value }) : obj[key] = value;
  var __export = (target, all) => {
    for (var name in all)
      __defProp(target, name, { get: all[name], enumerable: true });
  };
  var __copyProps = (to, from, except, desc) => {
    if (from && typeof from === "object" || typeof from === "function") {
      for (let key of __getOwnPropNames(from))
        if (!__hasOwnProp.call(to, key) && key !== except)
          __defProp(to, key, { get: () => from[key], enumerable: !(desc = __getOwnPropDesc(from, key)) || desc.enumerable });
    }
    return to;
  };
  var __toCommonJS = (mod) => __copyProps(__defProp({}, "__esModule", { value: true }), mod);
  var __publicField = (obj, key, value) => __defNormalProp(obj, typeof key !== "symbol" ? key + "" : key, value);

  // entry.ts
  var entry_exports = {};
  __export(entry_exports, {
    formatBookCss: () => formatBookCss
  });

  // node_modules/balanced-match/index.js
  function balanced(a, b, str) {
    if (a instanceof RegExp) a = maybeMatch(a, str);
    if (b instanceof RegExp) b = maybeMatch(b, str);
    const r = range(a, b, str);
    return r && {
      start: r[0],
      end: r[1],
      pre: str.slice(0, r[0]),
      body: str.slice(r[0] + a.length, r[1]),
      post: str.slice(r[1] + b.length)
    };
  }
  function maybeMatch(reg, str) {
    const m = str.match(reg);
    return m ? m[0] : null;
  }
  function range(a, b, str) {
    let begs, beg, left, right, result;
    let ai = str.indexOf(a);
    let bi = str.indexOf(b, ai + 1);
    let i = ai;
    if (ai >= 0 && bi > 0) {
      if (a === b) {
        return [ai, bi];
      }
      begs = [];
      left = str.length;
      while (i >= 0 && !result) {
        if (i === ai) {
          begs.push(i);
          ai = str.indexOf(a, i + 1);
        } else if (begs.length === 1) {
          result = [begs.pop(), bi];
        } else {
          beg = begs.pop();
          if (beg < left) {
            left = beg;
            right = bi;
          }
          bi = str.indexOf(b, i + 1);
        }
        i = ai < bi && ai >= 0 ? ai : bi;
      }
      if (begs.length) {
        result = [left, right];
      }
    }
    return result;
  }

  // css-parser/css-parser.ts
  function parseCss(css, options = {}) {
    const defaults = {
      preserveStatic: true,
      removeComments: false
    };
    const settings = Object.assign({}, defaults, options);
    const errors = [];
    function error(msg) {
      throw new Error(`CSS parse error: ${msg}`);
    }
    function match(re) {
      const m = re.exec(css);
      if (m) {
        css = css.slice(m[0].length);
        return m;
      }
    }
    function open() {
      return match(/^{\s*/);
    }
    function close() {
      return match(/^}/);
    }
    function whitespace() {
      match(/^\s*/);
    }
    function comment() {
      whitespace();
      if (css[0] !== "/" || css[1] !== "*") {
        return;
      }
      let i = 2;
      while (css[i] && (css[i] !== "*" || css[i + 1] !== "/")) {
        i++;
      }
      if (!css[i]) {
        return error("end of comment is missing");
      }
      const str = css.slice(2, i);
      css = css.slice(i + 2);
      return {
        type: "comment",
        comment: str
      };
    }
    function comments() {
      const cmnts = [];
      let c;
      while (c = comment()) {
        cmnts.push(c);
      }
      return settings.removeComments ? [] : cmnts;
    }
    function selector() {
      whitespace();
      while (css[0] === "}") {
        error("extra closing bracket");
      }
      const m = match(/^(("(?:\\"|[^"])*"|'(?:\\'|[^'])*'|[^{])+)/);
      if (m) {
        return m[0].trim().replace(/\/\*([^*]|[\r\n]|(\*+([^*/]|[\r\n])))*\*\/+/g, "").replace(/"(?:\\"|[^"])*"|'(?:\\'|[^'])*'/g, function(m2) {
          return m2.replace(/,/g, "\u200C");
        }).split(/\s*(?![^(]*\)),\s*/).map(function(s) {
          return s.replace(/\u200C/g, ",");
        });
      }
    }
    function declaration() {
      if (css[0] === "@") {
        return at_rule();
      }
      match(/^([;\s]*)+/);
      const comment_regexp = /\/\*[^*]*\*+([^/*][^*]*\*+)*\//g;
      let prop = match(/^(\*?[-#/*\\\w]+(\[[0-9a-z_-]+\])?)\s*/);
      if (!prop) {
        return;
      }
      prop = prop[0].trim();
      if (!match(/^:\s*/)) {
        return error("property missing ':'");
      }
      const val = match(
        /^((?:\/\*.*?\*\/|'(?:\\'|.)*?'|"(?:\\"|.)*?"|\((\s*'(?:\\'|.)*?'|"(?:\\"|.)*?"|[^)]*?)\s*\)|[^};])+)/
      );
      const ret = {
        type: "declaration",
        property: prop.replace(comment_regexp, ""),
        value: val ? val[0].replace(comment_regexp, "").trim() : ""
      };
      match(/^[;\s]*/);
      return ret;
    }
    function declarations() {
      if (!open()) {
        return error("missing '{'");
      }
      let d;
      let decls = comments();
      while (d = declaration()) {
        decls.push(d);
        decls = decls.concat(comments());
      }
      if (!close()) {
        return error("missing '}'");
      }
      return decls;
    }
    function keyframe() {
      whitespace();
      const vals = [];
      let m;
      while (m = match(/^((\d+\.\d+|\.\d+|\d+)%?|[a-z]+)\s*/)) {
        vals.push(m[1]);
        match(/^,\s*/);
      }
      if (vals.length) {
        return {
          type: "keyframe",
          values: vals,
          declarations: declarations()
        };
      }
    }
    function at_keyframes() {
      let m = match(/^@([-\w]+)?keyframes\s*/);
      if (!m) {
        return;
      }
      const vendor = m[1];
      m = match(/^([-\w]+)\s*/);
      if (!m) {
        return error("@keyframes missing name");
      }
      const name = m[1];
      if (!open()) {
        return error("@keyframes missing '{'");
      }
      let frame;
      let frames = comments();
      while (frame = keyframe()) {
        frames.push(frame);
        frames = frames.concat(comments());
      }
      if (!close()) {
        return error("@keyframes missing '}'");
      }
      return {
        type: "keyframes",
        name,
        vendor,
        keyframes: frames
      };
    }
    function at_page() {
      const m = match(/^@page */);
      if (m) {
        const sel = selector() || [];
        return { type: "page", selectors: sel, declarations: declarations() };
      }
    }
    function at_page_margin_box() {
      const m = match(/@(top|bottom|left|right)-(left|center|right|top|middle|bottom)-?(corner)?\s*/);
      if (m) {
        const name = `${m[1]}-${m[2]}` + (m[3] ? `-${m[3]}` : "");
        return { type: "page-margin-box", name, declarations: declarations() };
      }
    }
    function at_fontface() {
      const m = match(/^@font-face\s*/);
      if (m) {
        return { type: "font-face", declarations: declarations() };
      }
    }
    function at_supports() {
      const m = match(/^@supports *([^{]+)/);
      if (m) {
        return { type: "supports", supports: m[1].trim(), rules: rules() };
      }
    }
    function at_host() {
      const m = match(/^@host\s*/);
      if (m) {
        return { type: "host", rules: rules() };
      }
    }
    function at_media() {
      const m = match(/^@media([^{]+)*/);
      if (m) {
        return { type: "media", media: (m[1] || "").trim(), rules: rules() };
      }
    }
    function at_custom_m() {
      const m = match(/^@custom-media\s+(--[^\s]+)\s*([^{;]+);/);
      if (m) {
        return { type: "custom-media", name: m[1].trim(), media: m[2].trim() };
      }
    }
    function at_document() {
      const m = match(/^@([-\w]+)?document *([^{]+)/);
      if (m) {
        return {
          type: "document",
          document: m[2].trim(),
          vendor: m[1] ? m[1].trim() : null,
          rules: rules()
        };
      }
    }
    function at_x() {
      const m = match(/^@(import|charset|namespace)\s*([^;]+);/);
      if (m) {
        return { type: m[1], name: m[2].trim() };
      }
    }
    function at_rule() {
      whitespace();
      if (css[0] === "@") {
        const ret = at_x() || at_fontface() || at_media() || at_keyframes() || at_supports() || at_document() || at_custom_m() || at_host() || at_page() || at_page_margin_box();
        if (ret && !settings.preserveStatic) {
          let hasVarFunc = false;
          if (ret.declarations) {
            hasVarFunc = ret.declarations.some((decl) => /var\(/.test(decl.value));
          } else {
            const arr = ret.keyframes || ret.rules || [];
            hasVarFunc = arr.some(
              (obj) => (obj.declarations || []).some((decl) => /var\(/.test(decl.value))
            );
          }
          return hasVarFunc ? ret : {};
        }
        return ret;
      }
    }
    function rule() {
      if (!settings.preserveStatic) {
        const balancedMatch = balanced("{", "}", css);
        if (balancedMatch) {
          const hasVarDecl = /:(?:root|host)(?![.:#(])/.test(balancedMatch.pre) && /--\S*\s*:/.test(balancedMatch.body);
          const hasVarFunc = /var\(/.test(balancedMatch.body);
          if (!hasVarDecl && !hasVarFunc) {
            css = css.slice(balancedMatch.end + 1);
            return {};
          }
        }
      }
      const sel = selector() || [];
      const decls = settings.preserveStatic ? declarations() : declarations().filter((decl) => {
        const hasVarDecl = sel.some((s) => /:(?:root|host)(?![.:#(])/.test(s)) && /^--\S/.test(decl.property);
        const hasVarFunc = /var\(/.test(decl.value);
        return hasVarDecl || hasVarFunc;
      });
      if (!sel.length) {
        error("selector missing");
      }
      return {
        type: "rule",
        selectors: sel,
        declarations: decls
      };
    }
    function rules(core) {
      if (!core && !open()) {
        return error("missing '{'");
      }
      let node;
      let rules2 = comments();
      while (css.length && (core || css[0] !== "}") && (node = at_rule() || rule())) {
        if (node.type) {
          rules2.push(node);
        }
        rules2 = rules2.concat(comments());
      }
      if (!core && !close()) {
        return error("missing '}'");
      }
      return rules2;
    }
    return {
      type: "stylesheet",
      stylesheet: {
        rules: rules(true),
        errors
      }
    };
  }
  var css_parser_default = parseCss;

  // css-parser/css-stringify.ts
  function stringifyCss(tree, delim = "", cb) {
    const renderMethods = {
      charset(node) {
        return "@charset " + node.name + ";";
      },
      comment(node) {
        return node.comment.indexOf("__CSSVARSPONYFILL") === 0 ? "/*" + node.comment + "*/" : "";
      },
      "custom-media"(node) {
        return "@custom-media " + node.name + " " + node.media + ";";
      },
      declaration(node) {
        return node.property + ":" + node.value + ";";
      },
      document(node) {
        return "@" + (node.vendor || "") + "document " + node.document + "{" + visit(node.rules) + "}";
      },
      "font-face"(node) {
        return "@font-face{" + visit(node.declarations) + "}";
      },
      host(node) {
        return "@host{" + visit(node.rules) + "}";
      },
      import(node) {
        return "@import " + node.name + ";";
      },
      keyframe(node) {
        return node.values.join(",") + "{" + visit(node.declarations) + "}";
      },
      keyframes(node) {
        return "@" + (node.vendor || "") + "keyframes " + node.name + "{" + visit(node.keyframes) + "}";
      },
      media(node) {
        return "@media " + node.media + "{" + visit(node.rules) + "}";
      },
      namespace(node) {
        return "@namespace " + node.name + ";";
      },
      page(node) {
        return "@page " + (node.selectors.length ? node.selectors.join(", ") : "") + "{" + visit(node.declarations) + "}";
      },
      "page-margin-box"(node) {
        return "@" + node.name + "{" + visit(node.declarations) + "}";
      },
      rule(node) {
        const decls = node.declarations;
        if (decls.length) {
          return node.selectors.join(",") + "{" + visit(decls) + "}";
        }
      },
      supports(node) {
        return "@supports " + node.supports + "{" + visit(node.rules) + "}";
      }
    };
    function visit(nodes) {
      let buf = "";
      for (let i = 0; i < nodes.length; i++) {
        const n = nodes[i];
        if (cb) {
          cb(n);
        }
        const txt = renderMethods[n.type](n);
        if (txt) {
          buf += txt;
          if (txt.length && n.selectors) {
            buf += delim;
          }
        }
      }
      return buf;
    }
    return visit(tree.stylesheet.rules);
  }
  var css_stringify_default = stringifyCss;

  // book-data-loader/format-style-sheet.ts
  /**
   * @license BSD-3-Clause
   * Copyright (c) 2026, ッツ Reader Authors
   * All rights reserved.
   */
  var htmlRegex = /\s?html\s?/gi;
  var bodyRegex = /\s?body\s?/gi;
  function formatStyleSheet(bookData, parentSelector) {
    const cssTree = css_parser_default(bookData.styleSheet);
    const newRules = cssTree.stylesheet.rules.filter((r) => r.type === "rule").filter((r) => !r.selectors.some((s) => htmlRegex.test(s) || bodyRegex.test(s)));
    newRules.forEach((rule) => {
      const newDeclarations = {};
      rule.declarations = rule.declarations.filter(
        (d) => !/line-height$/.test(d.property) && !/text-indent$/.test(d.property)
      );
      const lineBreakFormatter = new LineBreakFormatter(rule.declarations, newDeclarations);
      rule.declarations.forEach((declaration) => {
        assignKeyValToObj(newDeclarations, convertPrefixedDeclaration(declaration));
        assignKeyValToObj(newDeclarations, convertFontFamily(declaration));
        assignKeyValToObj(newDeclarations, lineBreakFormatter.convert(declaration));
      });
      Object.entries(newDeclarations).forEach(([property, value]) => {
        rule.declarations.push({
          type: "declaration",
          property,
          value
        });
      });
      rule.declarations = rule.declarations.filter((d) => !/writing-mode\s*$/.test(d.property));
    });
    newRules.push(getGeckoBrSolutionRule());
    newRules.forEach((rule) => {
      rule.selectors = encapsulatedSelectors(rule.selectors, parentSelector);
    });
    return css_stringify_default({
      stylesheet: {
        rules: newRules
      },
      type: "stylesheet"
    });
  }
  function encapsulatedSelectors(selectors, parentSelector) {
    return selectors.map((selector) => `${parentSelector} ${selector}`);
  }
  function assignKeyValToObj(obj, keyValObj) {
    if (keyValObj) {
      obj[keyValObj.key] = keyValObj.value;
    }
    return obj;
  }
  function convertPrefixedDeclaration(declaration) {
    const regexResult = /(?:(?:-epub-)|(?:-webkit-))(.+)/i.exec(declaration.property);
    if (regexResult) {
      return {
        key: regexResult[1],
        value: declaration.value
      };
    }
    return void 0;
  }
  function convertFontFamily(declaration) {
    if (declaration.property === "font-family") {
      let newValue = declaration.value;
      if (newValue.includes("sans-serif")) {
        newValue = `var(--font-family-sans-serif, Noto Sans JP, sans-serif)`;
      } else if (newValue.includes("serif")) {
        newValue = `var(--font-family-serif, Noto Serif JP, serif)`;
      }
      return {
        key: declaration.property,
        value: newValue
      };
    }
    return void 0;
  }
  var LineBreakFormatter = class {
    constructor(ruleDeclarations, newDeclarations) {
      this.ruleDeclarations = ruleDeclarations;
      this.newDeclarations = newDeclarations;
      __publicField(this, "hasLineBreakDefined");
    }
    convert(declaration) {
      if (/(?:(?:-epub-)|(?:-webkit-))?word-break$/i.exec(declaration.property) && declaration.value === "break-all") {
        if (this.hasLineBreakDefined === void 0) {
          this.hasLineBreakDefined = this.ruleDeclarations.some(
            (d) => d.type === "declaration" && d.property === "line-break"
          );
        }
        if (!this.hasLineBreakDefined && !this.newDeclarations["line-break"]) {
          return {
            key: "line-break",
            value: "loose"
          };
        }
      }
      return void 0;
    }
  };
  function getGeckoBrSolutionRule() {
    return {
      type: "rule",
      selectors: ["br"],
      declarations: [
        {
          type: "declaration",
          property: "display",
          value: "inline!important"
        }
      ]
    };
  }

  // entry.ts
  function formatBookCss(css, parentSelector) {
    return formatStyleSheet({ styleSheet: css }, parentSelector);
  }
  return __toCommonJS(entry_exports);
})();
