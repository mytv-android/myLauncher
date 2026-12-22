(function () {
  'use strict';

  var INSTANCES = typeof WeakMap === 'function' ? new WeakMap() : null;
  var INSTANCE_UID = 0;
  var SVG_NS = 'http://www.w3.org/2000/svg';
  var EVENT_UID = 0;

  var ICONS = {
    harness: '<path d="M7 4.5h10M7 19.5h10M4.5 7v10M19.5 7v10"/><rect x="3" y="3" width="5" height="5" rx="1.7"/><rect x="16" y="3" width="5" height="5" rx="1.7"/><rect x="3" y="16" width="5" height="5" rx="1.7"/><rect x="16" y="16" width="5" height="5" rx="1.7"/><path d="M9.5 9.5h5v5h-5z"/>',
    plus: '<path d="M12 5v14M5 12h14"/>',
    send: '<path d="m3 4 18 8-18 8 3-8zM6 12h15"/>',
    stop: '<rect x="6" y="6" width="12" height="12" rx="2"/>',
    close: '<path d="m6 6 12 12M18 6 6 18"/>',
    expand: '<path d="M9 4H4v5M20 15v5h-5M4 4l6 6M20 20l-6-6"/>',
    collapse: '<path d="M4 9h5V4M20 15h-5v5M9 9 3 3M15 15l6 6"/>',
    trash: '<path d="M4 7h16M9 7V4h6v3M6 7l1 13h10l1-13M10 11v6M14 11v6"/>',
    refresh: '<path d="M20 5v5h-5"/><path d="M19 10a7 7 0 1 0 1 5"/>',
    back: '<path d="m15 5-7 7 7 7"/>',
    check: '<path d="M4 12.5l5 5L20 6.5"/>'
  };

  var AUTO_LABEL = '自动选择';
  var AGENT_LABELS = {
    general: '综合助手',
    diagnostics: '故障诊断',
    settings: '设置管家',
    history: '观影洞察',
    discovery: '找片助手'
  };
  var AGENT_ORDER = ['general', 'diagnostics', 'settings', 'history', 'discovery'];

  var DIALECT_LABELS = {
    'openai-chat': 'OpenAI Chat Completions',
    'openai-responses': 'OpenAI Responses',
    'azure-openai': 'Azure OpenAI',
    'anthropic-messages': 'Anthropic Messages',
    'gemini-generate-content': 'Gemini Generate Content',
    'ollama-chat': 'Ollama Chat'
  };
  var DIALECT_ORDER = ['openai-chat', 'openai-responses', 'azure-openai', 'anthropic-messages', 'gemini-generate-content', 'ollama-chat'];

  var REASONING_LEVELS = [
    { id: 'default', label: '默认' },
    { id: 'none', label: '关闭' },
    { id: 'low', label: '低' },
    { id: 'medium', label: '中' },
    { id: 'high', label: '高' },
    { id: 'xhigh', label: '极高' },
    { id: 'max', label: '最高' }
  ];
  var REASONING_LABELS = {};
  REASONING_LEVELS.forEach(function (item) { REASONING_LABELS[item.id] = item.label; });

  var PERMISSION_LABELS = {
    history_collection: '浏览记录采集',
    history: '浏览记录',
    playback: '播放诊断',
    apps: '应用列表',
    media: '本机文件名',
    logs: '运行日志'
  };
  var PERMISSION_ORDER = ['history_collection', 'history', 'playback', 'apps', 'media', 'logs'];

  var TOOL_STATE_LABELS = {
    preparing: '正在准备工具',
    ready: '就绪',
    approval: '等待确认',
    running: '正在执行',
    completed: '完成',
    denied: '已拒绝',
    failed: '失败'
  };

  function h(tag, attrs) {
    var node = document.createElement(tag);
    if (attrs) {
      for (var key in attrs) {
        if (!Object.prototype.hasOwnProperty.call(attrs, key)) continue;
        var value = attrs[key];
        if (value === null || value === undefined || value === false) continue;
        if (key === 'class') node.className = value;
        else if (key === 'text') node.textContent = value;
        else if (key === 'value') node.value = value;
        else if (key === 'checked') node.checked = !!value;
        else if (key === 'open') node.open = !!value;
        else if (key === 'disabled') { if (value) node.disabled = true; }
        else if (key === 'hidden') { if (value) node.hidden = true; }
        else if (key.slice(0, 2) === 'on' && typeof value === 'function') node.addEventListener(key.slice(2).toLowerCase(), value);
        else if (value === true) node.setAttribute(key, '');
        else node.setAttribute(key, String(value));
      }
    }
    for (var i = 2; i < arguments.length; i++) appendChild(node, arguments[i]);
    return node;
  }

  function appendChild(node, child) {
    if (child === null || child === undefined || child === false) return;
    if (Array.isArray(child)) {
      for (var i = 0; i < child.length; i++) appendChild(node, child[i]);
      return;
    }
    if (typeof Node !== 'undefined' && child instanceof Node) node.appendChild(child);
    else node.appendChild(document.createTextNode(String(child)));
  }

  function setChildren(node, children) {
    while (node.firstChild) node.removeChild(node.firstChild);
    appendChild(node, children);
  }

  function icon(name) {
    var svg = document.createElementNS(SVG_NS, 'svg');
    svg.setAttribute('class', 'mh-ico');
    svg.setAttribute('viewBox', '0 0 24 24');
    svg.setAttribute('aria-hidden', 'true');
    svg.innerHTML = ICONS[name] || '';
    return svg;
  }

  function pickString() {
    for (var i = 0; i < arguments.length; i++) {
      var value = arguments[i];
      if (typeof value === 'string' && value !== '') return value;
    }
    return '';
  }

  function asString(value) {
    return value === null || value === undefined ? '' : String(value);
  }

  function asNumber(value, fallback) {
    var n = Number(value);
    return isFinite(n) ? n : (fallback || 0);
  }

  function normalizeTime(value) {
    var n = Number(value);
    if (!isFinite(n) || n <= 0) return 0;
    if (n < 100000000000) n *= 1000;
    return n;
  }

  function formatTime(value) {
    var n = normalizeTime(value);
    if (!n) return '';
    var d = new Date(n);
    if (isNaN(d.getTime())) return '';
    var p = function (v) { return String(v).padStart(2, '0'); };
    return d.getFullYear() + '-' + p(d.getMonth() + 1) + '-' + p(d.getDate()) + ' ' + p(d.getHours()) + ':' + p(d.getMinutes());
  }

  function parseMaybeJson(value) {
    if (value === null || value === undefined) return null;
    if (typeof value === 'object') return value;
    if (typeof value !== 'string') return null;
    var text = value.trim();
    if (!text) return null;
    try { return JSON.parse(text); } catch (_) { return null; }
  }

  function prettyValue(value) {
    if (value === null || value === undefined || value === '') return '';
    if (typeof value === 'string') {
      var parsed = parseMaybeJson(value);
      if (parsed && typeof parsed === 'object') {
        try { return JSON.stringify(parsed, null, 2); } catch (_) {}
      }
      return value;
    }
    try { return JSON.stringify(value, null, 2); } catch (_) { return String(value); }
  }

  function extractError(data, status) {
    if (status === 401) return '连接已断开';
    var value = data;
    if (typeof value === 'string') {
      var parsed = parseMaybeJson(value);
      if (parsed && typeof parsed === 'object') value = parsed;
    }
    if (value && typeof value === 'object') {
      if (value.error !== undefined && value.error !== null) {
        if (typeof value.error === 'string') return value.error;
        if (typeof value.error === 'object') {
          var code = pickString(value.error.code, '');
          var message = pickString(value.error.message, '');
          if (message) return code ? code + ': ' + message : message;
          if (code) return code;
        }
      }
      if (typeof value.message === 'string' && value.message) return value.message;
      if (typeof value.detail === 'string' && value.detail) return value.detail;
      if (typeof value.code === 'string' && value.code) return value.code;
    }
    if (status && status !== 200) return 'HTTP ' + status;
    return '失败';
  }

  function networkErrorText(err) {
    if (!err) return '连接已断开';
    if (typeof err === 'string') return err;
    var message = String(err.message || '');
    if (!message || /failed to fetch|load failed|networkerror|fetch failed|aborted/i.test(message)) return '连接已断开';
    return message;
  }

  function errorMessage(err) {
    if (!err) return '失败';
    if (typeof err === 'string') return err;
    if (typeof err.message === 'string' && err.message) return err.message;
    return '失败';
  }

  function redactSecret(text, secret) {
    if (!secret || !text) return text;
    var value = String(text);
    if (secret.length >= 3) value = value.split(secret).join('••••');
    return value;
  }

  function ApiError(message, status, data) {
    this.name = 'ApiError';
    this.message = message || '失败';
    this.status = typeof status === 'number' ? status : 0;
    this.data = data;
  }
  ApiError.prototype = Object.create(Error.prototype);
  ApiError.prototype.constructor = ApiError;

  function agentLabel(id) {
    if (!id || id === 'auto') return AUTO_LABEL;
    return AGENT_LABELS[id] || String(id);
  }

  function dialectLabel(id) {
    if (!id) return '';
    return DIALECT_LABELS[id] || String(id);
  }

  function reasoningLabel(id) {
    if (!id) return REASONING_LABELS['default'];
    return REASONING_LABELS[id] || String(id);
  }

  function permissionLabel(id) {
    return PERMISSION_LABELS[id] || String(id);
  }

  function blankDraft() {
    return {
      id: '',
      name: '',
      dialect: 'openai-chat',
      baseUrl: '',
      model: '',
      reasoning: 'default',
      azureDeployment: '',
      azureApiVersion: '',
      reasoningMapping: 'auto',
      secretHeaderName: '',
      secretPrefix: '',
      extraHeaders: {},
      extraHeadersText: '{}',
      hasSecret: false
    };
  }

  function copyEndpointForDraft(ep) {
    var headers = {};
    try { headers = JSON.parse(JSON.stringify(ep.extraHeaders || {})); } catch (_) { headers = {}; }
    return {
      id: ep.id,
      name: ep.name,
      dialect: ep.dialect || 'openai-chat',
      baseUrl: ep.baseUrl,
      model: ep.model,
      reasoning: ep.reasoning || 'default',
      azureDeployment: ep.azureDeployment || '',
      azureApiVersion: ep.azureApiVersion || '',
      reasoningMapping: ep.reasoningMapping || 'auto',
      secretHeaderName: ep.secretHeaderName || '',
      secretPrefix: ep.secretPrefix || '',
      extraHeaders: headers,
      extraHeadersText: JSON.stringify(headers, null, 2),
      hasSecret: !!ep.hasSecret
    };
  }

  function draftToProfile(draft) {
    var extraText = String(draft.extraHeadersText || '').trim();
    var headers = {};
    if (extraText) {
      var parsed;
      try { parsed = JSON.parse(extraText); } catch (err) {
        throw new Error('自定义请求头: ' + (err && err.message ? err.message : 'JSON'));
      }
      if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
        throw new Error('自定义请求头 JSON');
      }
      var keys = Object.keys(parsed);
      for (var i = 0; i < keys.length; i++) {
        var key = keys[i];
        if (typeof parsed[key] !== 'string') throw new Error('自定义请求头 JSON');
        headers[key] = parsed[key];
      }
    }
    return {
      id: draft.id || '',
      name: String(draft.name || '').trim(),
      dialect: String(draft.dialect || 'openai-chat'),
      baseUrl: String(draft.baseUrl || '').trim(),
      model: String(draft.model || '').trim(),
      reasoning: String(draft.reasoning || 'default'),
      azureDeployment: String(draft.azureDeployment || '').trim(),
      azureApiVersion: String(draft.azureApiVersion || '').trim(),
      reasoningMapping: String(draft.reasoningMapping || 'auto').trim() || 'auto',
      secretHeaderName: String(draft.secretHeaderName || '').trim(),
      secretPrefix: String(draft.secretPrefix || ''),
      extraHeaders: headers
    };
  }

  function normalizeAgents(raw) {
    var list = [];
    var seen = {};
    var autoId = 'auto';
    if (Array.isArray(raw)) {
      for (var i = 0; i < raw.length; i++) {
        var item = raw[i];
        var id = '';
        var label = '';
        if (typeof item === 'string') id = item;
        else if (item && typeof item === 'object') {
          id = pickString(asString(item.id), asString(item.agent), asString(item.value));
          label = pickString(item.label, item.name, item.title, '');
        }
        if (!id) continue;
        if (id === 'auto' || label === AUTO_LABEL) {
          autoId = id;
          continue;
        }
        if (seen[id]) continue;
        seen[id] = true;
        list.push({ id: id, label: label || AGENT_LABELS[id] || id });
      }
    }
    if (!list.length) {
      for (var j = 0; j < AGENT_ORDER.length; j++) {
        var aid = AGENT_ORDER[j];
        list.push({ id: aid, label: AGENT_LABELS[aid] });
      }
    }
    return { list: list, autoId: autoId };
  }

  function normalizeDialects(raw) {
    var list = [];
    var seen = {};
    if (Array.isArray(raw)) {
      for (var i = 0; i < raw.length; i++) {
        var item = raw[i];
        var id = '';
        var label = '';
        if (typeof item === 'string') id = item;
        else if (item && typeof item === 'object') {
          id = pickString(asString(item.id), asString(item.value));
          label = pickString(item.label, item.name, item.title, '');
        }
        if (!id || seen[id]) continue;
        seen[id] = true;
        if (!label || label === id) label = dialectLabel(id);
        list.push({ id: id, label: label });
      }
    }
    if (!list.length) {
      for (var j = 0; j < DIALECT_ORDER.length; j++) {
        var did = DIALECT_ORDER[j];
        list.push({ id: did, label: DIALECT_LABELS[did] });
      }
    }
    return list;
  }

  function normalizeEndpoints(raw) {
    if (!Array.isArray(raw)) return [];
    var list = [];
    for (var i = 0; i < raw.length; i++) {
      var item = raw[i];
      if (!item || typeof item !== 'object') continue;
      var id = asString(item.id);
      if (!id) continue;
      var dialect = item.dialect;
      if (dialect && typeof dialect === 'object') dialect = dialect.id;
      var extra = item.extraHeaders !== undefined ? item.extraHeaders : item.extra_headers;
      if (typeof extra === 'string') extra = parseMaybeJson(extra);
      var headers = {};
      if (extra && typeof extra === 'object' && !Array.isArray(extra)) {
        var keys = Object.keys(extra);
        for (var k = 0; k < keys.length; k++) {
          var key = keys[k];
          headers[key] = extra[key] === null || extra[key] === undefined ? '' : String(extra[key]);
        }
      }
      list.push({
        id: id,
        name: pickString(asString(item.name), id),
        dialect: pickString(asString(dialect), 'openai-chat'),
        baseUrl: asString(item.baseUrl !== undefined ? item.baseUrl : item.base_url),
        model: asString(item.model),
        reasoning: pickString(asString(item.reasoning), 'default'),
        azureDeployment: asString(item.azureDeployment !== undefined ? item.azureDeployment : item.azure_deployment),
        azureApiVersion: asString(item.azureApiVersion !== undefined ? item.azureApiVersion : item.azure_api_version),
        reasoningMapping: pickString(asString(item.reasoningMapping !== undefined ? item.reasoningMapping : item.reasoning_mapping), 'auto'),
        secretHeaderName: asString(item.secretHeaderName !== undefined ? item.secretHeaderName : (item.secretHeader !== undefined ? item.secretHeader : item.secret_header)),
        secretPrefix: asString(item.secretPrefix !== undefined ? item.secretPrefix : item.secret_prefix),
        extraHeaders: headers,
        hasSecret: item.hasSecret === true || item.has_secret === true || item.has_secret === 'true'
      });
    }
    return list;
  }

  function normalizeConversations(raw) {
    if (!Array.isArray(raw)) return [];
    var list = [];
    for (var i = 0; i < raw.length; i++) {
      var item = raw[i];
      if (!item || typeof item !== 'object') continue;
      var id = pickString(asString(item.id), asString(item.conversationId), asString(item.conversation_id));
      if (!id) continue;
      var agent = item.agent !== undefined ? item.agent : (item.agentId !== undefined ? item.agentId : item.agent_id);
      if (agent && typeof agent === 'object') agent = agent.id;
      list.push({
        id: id,
        title: pickString(asString(item.title), id),
        agent: asString(agent),
        endpointId: pickString(asString(item.endpointId), asString(item.endpoint_id)),
        model: asString(item.model),
        updatedAt: normalizeTime(item.updatedAt !== undefined ? item.updatedAt : (item.updated_at !== undefined ? item.updated_at : item.createdAt)),
        createdAt: normalizeTime(item.createdAt !== undefined ? item.createdAt : item.created_at)
      });
    }
    return list;
  }

  function normalizeMessages(raw) {
    if (!Array.isArray(raw)) return [];
    var list = [];
    for (var i = 0; i < raw.length; i++) {
      var item = raw[i];
      if (!item || typeof item !== 'object') continue;
      var nativeRaw = item.nativeJson !== undefined ? item.nativeJson : item.native_json;
      var native = parseMaybeJson(nativeRaw);
      var callId = '';
      var toolName = '';
      if (native && typeof native === 'object') {
        callId = pickString(asString(native.callId), asString(native.call_id));
        toolName = pickString(asString(native.name), asString(native.tool));
      }
      list.push({
        id: pickString(asString(item.id), asString(item.position), String(i)),
        conversationId: pickString(asString(item.conversationId), asString(item.conversation_id)),
        role: pickString(asString(item.role), 'assistant'),
        text: asString(item.text),
        reasoning: asString(item.reasoning),
        callId: callId,
        toolName: toolName,
        createdAt: normalizeTime(item.createdAt !== undefined ? item.createdAt : item.created_at)
      });
    }
    return list;
  }

  function normalizeEvent(raw, fallbackId) {
    var obj = raw && typeof raw === 'object' ? raw : {};
    var payload = obj.payload;
    if (payload === undefined && obj.data !== undefined) payload = obj.data;
    var parsed = parseMaybeJson(payload);
    if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
      parsed = (payload && typeof payload === 'object' && !Array.isArray(payload)) ? payload : {};
    }
    var rawId = '';
    if (obj.id !== undefined && obj.id !== null && obj.id !== '') rawId = String(obj.id);
    else if (obj.seq !== undefined && obj.seq !== null && obj.seq !== '') rawId = String(obj.seq);
    else if (fallbackId !== undefined && fallbackId !== null && fallbackId !== '') rawId = String(fallbackId);
    var seqNum = Number(obj.seq);
    var runId = pickString(asString(obj.runId), asString(obj.run_id));
    var conversationId = pickString(asString(obj.conversationId), asString(obj.conversation_id));
    var type = pickString(asString(obj.type), asString(obj.event));
    var createdAt = normalizeTime(obj.createdAtMillis !== undefined ? obj.createdAtMillis : (obj.createdAt !== undefined ? obj.createdAt : obj.created_at));
    return {
      id: rawId || ('u' + (++EVENT_UID)),
      wireId: rawId,
      seq: isFinite(seqNum) ? seqNum : (isFinite(Number(rawId)) ? Number(rawId) : 0),
      runId: runId,
      conversationId: conversationId,
      type: type,
      payload: parsed,
      createdAt: createdAt
    };
  }

  function normalizePermissions(raw) {
    var map = {};
    var order = [];
    function put(category, granted) {
      if (!category) return;
      var key = category === 'historyCollection' ? 'history_collection' : String(category);
      if (!Object.prototype.hasOwnProperty.call(map, key)) order.push(key);
      map[key] = granted === true || granted === 'true' || granted === 1 || granted === '1';
    }
    function putMap(obj) {
      if (!obj || typeof obj !== 'object' || Array.isArray(obj)) return;
      var keys = Object.keys(obj);
      for (var i = 0; i < keys.length; i++) {
        var key = keys[i];
        var val = obj[key];
        if (val && typeof val === 'object' && ('granted' in val || 'enabled' in val)) {
          put(key, val.granted !== undefined ? val.granted : val.enabled);
        } else if (typeof val === 'boolean' || typeof val === 'string' || typeof val === 'number') {
          put(key, val);
        }
      }
    }
    if (Array.isArray(raw)) {
      for (var a = 0; a < raw.length; a++) {
        var item = raw[a];
        if (!item || typeof item !== 'object') continue;
        var id = pickString(asString(item.category), asString(item.id), asString(item.key));
        put(id, item.granted !== undefined ? item.granted : (item.enabled !== undefined ? item.enabled : item.value));
      }
    } else if (raw && typeof raw === 'object') {
      if (raw.permissions && typeof raw.permissions === 'object') {
        var nested = normalizePermissions(raw.permissions);
        for (var n = 0; n < nested.length; n++) put(nested[n].category, nested[n].granted);
      }
      if (raw.readGrants && typeof raw.readGrants === 'object') putMap(raw.readGrants);
      if (raw.historyCollection !== undefined) put('history_collection', raw.historyCollection);
      else if (raw.history_collection !== undefined) put('history_collection', raw.history_collection);
      var keys = Object.keys(raw);
      for (var k = 0; k < keys.length; k++) {
        var key = keys[k];
        if (key === 'permissions' || key === 'readGrants' || key === 'historyCollection' || key === 'history_collection') continue;
        var val = raw[key];
        if (val && typeof val === 'object' && ('granted' in val || 'enabled' in val)) {
          put(key, val.granted !== undefined ? val.granted : val.enabled);
        } else if (typeof val === 'boolean' || typeof val === 'string' || typeof val === 'number') {
          put(key, val);
        }
      }
    }
    var result = [];
    var seen = {};
    if (!order.length) {
      for (var d = 0; d < PERMISSION_ORDER.length; d++) {
        var cat = PERMISSION_ORDER[d];
        result.push({ category: cat, label: permissionLabel(cat), granted: false });
      }
      return result;
    }
    for (var j = 0; j < PERMISSION_ORDER.length; j++) {
      var known = PERMISSION_ORDER[j];
      if (Object.prototype.hasOwnProperty.call(map, known)) {
        result.push({ category: known, label: permissionLabel(known), granted: !!map[known] });
        seen[known] = true;
      }
    }
    for (var m = 0; m < order.length; m++) {
      var other = order[m];
      if (seen[other]) continue;
      result.push({ category: other, label: permissionLabel(other), granted: !!map[other] });
    }
    return result;
  }

  function toolResultState(result, explicit) {
    var parsed = parseMaybeJson(result);
    if (parsed && typeof parsed === 'object' && parsed.error !== undefined && parsed.error !== null) {
      var err = parsed.error;
      var code = '';
      if (typeof err === 'object') code = pickString(asString(err.code));
      else code = String(err);
      if (code === 'USER_DENIED') return 'denied';
      return 'failed';
    }
    if (explicit) {
      var value = String(explicit);
      if (value === 'completed' || value === 'failed' || value === 'denied') return value;
    }
    return 'completed';
  }

  function eventErrorMessage(payload) {
    if (!payload || typeof payload !== 'object') return '失败';
    if (payload.error !== undefined && payload.error !== null) {
      if (typeof payload.error === 'string') return payload.error;
      if (typeof payload.error === 'object') {
        var code = pickString(asString(payload.error.code));
        var message = pickString(asString(payload.error.message));
        if (message) return code ? code + ': ' + message : message;
        if (code) return code;
      }
    }
    return pickString(asString(payload.message), asString(payload.code), '失败');
  }

  function gatewayLooksFetchLike(fn) {
    if (!fn) return false;
    if (fn.__mhStyle === 'fetch') return true;
    if (fn.__mhStyle === 'json') return false;
    var len = 0;
    try { len = fn.length; } catch (_) { len = 3; }
    var src = '';
    try { src = Function.prototype.toString.call(fn); } catch (_) { src = ''; }
    var match = src.match(/^[^(]*\(([^)]*)\)/);
    if (match) {
      var first = match[1].split(',')[0].trim().replace(/^\.\.\./, '');
      if (/^(method|verb)$/i.test(first)) return false;
      if (/^(url|path|endpoint)$/i.test(first)) return true;
    }
    if (len === 1) return true;
    if (len >= 3) return false;
    if (len === 2) return true;
    return false;
  }

  function isResponseLike(value) {
    return !!(value && typeof value === 'object' &&
      typeof value.json === 'function' && typeof value.text === 'function' &&
      (typeof value.status === 'number' || typeof value.ok === 'boolean'));
  }

  function makeDecoder() {
    if (typeof TextDecoder === 'function') {
      try {
        return new TextDecoder('utf-8');
      } catch (_) {}
    }
    return {
      decode: function (bytes, options) {
        var binary = '';
        if (bytes) {
          for (var i = 0; i < bytes.length; i++) binary += String.fromCharCode(bytes[i]);
        }
        if (options && options.stream) return binary;
        try { return decodeURIComponent(escape(binary)); } catch (_) { return binary; }
      }
    };
  }

  function appendInlineMd(parent, text, depth) {
    if (!text) return;
    if (depth > 8) { parent.appendChild(document.createTextNode(text)); return; }
    var i = 0;
    var plain = '';
    function flush() {
      if (plain) { parent.appendChild(document.createTextNode(plain)); plain = ''; }
    }
    while (i < text.length) {
      var ch = text.charAt(i);
      if (ch === '\\' && i + 1 < text.length) { plain += text.charAt(i + 1); i += 2; continue; }
      if (ch === '`') {
        var codeEnd = text.indexOf('`', i + 1);
        if (codeEnd > i) {
          flush();
          parent.appendChild(h('code', { class: 'mh-md-code-inline', text: text.slice(i + 1, codeEnd) }));
          i = codeEnd + 1;
          continue;
        }
      }
      if ((ch === '*' || ch === '_') && text.charAt(i + 1) === ch) {
        var marker = ch + ch;
        var strongEnd = text.indexOf(marker, i + 2);
        if (strongEnd > i + 1) {
          flush();
          var strong = document.createElement('strong');
          appendInlineMd(strong, text.slice(i + 2, strongEnd), depth + 1);
          parent.appendChild(strong);
          i = strongEnd + 2;
          continue;
        }
      }
      if (ch === '*' || ch === '_') {
        var emEnd = text.indexOf(ch, i + 1);
        if (emEnd > i + 1 && !/\s/.test(text.charAt(i + 1))) {
          flush();
          var em = document.createElement('em');
          appendInlineMd(em, text.slice(i + 1, emEnd), depth + 1);
          parent.appendChild(em);
          i = emEnd + 1;
          continue;
        }
      }
      if (ch === '~' && text.charAt(i + 1) === '~') {
        var delEnd = text.indexOf('~~', i + 2);
        if (delEnd > i + 1) {
          flush();
          var del = document.createElement('del');
          appendInlineMd(del, text.slice(i + 2, delEnd), depth + 1);
          parent.appendChild(del);
          i = delEnd + 2;
          continue;
        }
      }
      if (ch === '[') {
        var labelEnd = text.indexOf('](', i + 1);
        if (labelEnd > i) {
          var urlEnd = text.indexOf(')', labelEnd + 2);
          if (urlEnd > labelEnd + 1) {
            var label = text.slice(i + 1, labelEnd);
            var url = text.slice(labelEnd + 2, urlEnd);
            flush();
            if (/^https?:\/\//i.test(url)) {
              var link = h('a', { href: url, target: '_blank', rel: 'noopener noreferrer', class: 'mh-md-link' });
              appendInlineMd(link, label || url, depth + 1);
              parent.appendChild(link);
            } else {
              var linkText = h('span', { class: 'mh-md-link' });
              appendInlineMd(linkText, label || url, depth + 1);
              parent.appendChild(linkText);
            }
            if (url && url !== label) parent.appendChild(document.createTextNode(' (' + url + ')'));
            i = urlEnd + 1;
            continue;
          }
        }
      }
      plain += ch;
      i++;
    }
    flush();
  }

  function renderMarkdown(value) {
    var lines = String(value == null ? '' : value).replace(/\r\n?/g, '\n').split('\n');
    var root = h('div', { class: 'mh-md' });
    var paragraph = [];
    var i = 0;
    function flushParagraph() {
      if (!paragraph.length) return;
      var p = h('div', { class: 'mh-md-p' });
      for (var pIdx = 0; pIdx < paragraph.length; pIdx++) {
        if (pIdx) p.appendChild(document.createElement('br'));
        appendInlineMd(p, paragraph[pIdx], 0);
      }
      root.appendChild(p);
      paragraph = [];
    }
    while (i < lines.length) {
      var line = lines[i];
      var trimmed = line.trim();
      if (!trimmed) { flushParagraph(); i++; continue; }
      var fenceMatch = /^\s*(```+|~~~+)\s*([^\s`]*)/.exec(line);
      if (fenceMatch) {
        flushParagraph();
        var fenceMarker = fenceMatch[1].slice(0, 3);
        var codeLines = [];
        i++;
        while (i < lines.length && lines[i].trim().indexOf(fenceMarker) !== 0) { codeLines.push(lines[i]); i++; }
        if (i < lines.length) i++;
        if (fenceMatch[2]) root.appendChild(h('div', { class: 'mh-md-lang', text: fenceMatch[2] }));
        var pre = h('pre', { class: 'mh-md-pre' });
        pre.appendChild(h('code', { text: codeLines.join('\n') }));
        root.appendChild(pre);
        continue;
      }
      var headingMatch = /^(#{1,6})\s+(.*?)\s*#*\s*$/.exec(line);
      if (headingMatch) {
        flushParagraph();
        var heading = h('div', { class: 'mh-md-h mh-md-h' + Math.min(headingMatch[1].length, 4) });
        appendInlineMd(heading, headingMatch[2], 0);
        root.appendChild(heading);
        i++;
        continue;
      }
      if (/^\s*([-*_])(\s*\1){2,}\s*$/.test(line)) {
        flushParagraph();
        root.appendChild(h('hr', { class: 'mh-md-hr' }));
        i++;
        continue;
      }
      if (/^\s*>/.test(line)) {
        flushParagraph();
        var quote = h('div', { class: 'mh-md-quote' });
        var quoteIdx = 0;
        while (i < lines.length && /^\s*>/.test(lines[i])) {
          if (quoteIdx) quote.appendChild(document.createElement('br'));
          appendInlineMd(quote, lines[i].replace(/^\s*>\s?/, ''), 0);
          quoteIdx++;
          i++;
        }
        root.appendChild(quote);
        continue;
      }
      var listMatch = /^(\s*)([-*+]|\d+[.)])\s+(.*)$/.exec(line);
      if (listMatch) {
        flushParagraph();
        var indent = listMatch[1].replace(/\t/g, '  ').length;
        var marker = (listMatch[2] === '-' || listMatch[2] === '*' || listMatch[2] === '+')
          ? (indent >= 2 ? '\u25E6' : '\u2022') : listMatch[2];
        var item = h('div', { class: 'mh-md-li' });
        item.style.paddingLeft = (Math.min(4, Math.floor(indent / 2)) * 14) + 'px';
        item.appendChild(h('span', { class: 'mh-md-li-mark', text: marker }));
        var itemText = h('span', { class: 'mh-md-li-text' });
        appendInlineMd(itemText, listMatch[3], 0);
        item.appendChild(itemText);
        root.appendChild(item);
        i++;
        continue;
      }
      paragraph.push(trimmed);
      i++;
    }
    flushParagraph();
    return root;
  }

  function mount(options) {
    var opts = options || {};
    var root = opts.root;
    if (!root || root.nodeType !== 1) throw new TypeError('root');
    if (INSTANCES) {
      var existing = INSTANCES.get(root);
      if (existing && existing.destroy) existing.destroy();
    }

    var baseUrl = typeof opts.baseUrl === 'string' ? opts.baseUrl.replace(/\/+$/, '') : '';
    var destroyed = false;
    var eventSeqFallback = 0;
    var timelineFrame = 0;
    var timelineFrameIsRaf = false;
    var bodyLocked = false;
    var savedBodyOverflow = '';
    var keyListenerAttached = false;
    var mediaQuery = null;

    var state = {
      loaded: false,
      loading: false,
      loadSeq: 0,
      loadError: '',
      agents: normalizeAgents(null).list,
      autoAgentId: 'auto',
      dialects: normalizeDialects(null),
      endpoints: [],
      endpointDraft: null,
      endpointError: '',
      endpointStatus: '',
      endpointStatusKind: '',
      endpointAdvancedOpen: false,
      endpointSaving: false,
      endpointTesting: false,
      endpointDeleting: false,
      conversations: [],
      activeConversationId: '',
      selectedConversationId: '',
      messagesByConv: new Map(),
      convEvents: new Map(),
      eventsByRun: new Map(),
      lastIds: new Map(),
      permissions: normalizePermissions(null),
      canChat: true,
      selectedAgent: 'auto',
      selectedEndpointId: '',
      draftText: '',
      view: 'chat',
      overlayOpen: false,
      expanded: false,
      modal: null,
      modalBusy: false,
      runId: '',
      runConversationId: '',
      runStatus: 'idle',
      runError: '',
      runErrorConversationId: '',
      connection: 'idle',
      stopping: false,
      sending: false,
      creatingConversation: false,
      finishing: false,
      deletingConversation: '',
      live: emptyLive(),
      chatError: '',
      sessionError: '',
      privacyError: '',
      privacyBusy: new Set(),
      decisionBusy: new Set(),
      decisionSent: new Map(),
      stickToBottom: true,
      resumeSuppressedRunId: '',
      sseGeneration: 0,
      sseController: null,
      sseReader: null,
      sseWait: null
    };

    function emptyLive() {
      return {
        runId: '',
        conversationId: '',
        userText: '',
        segments: [],
        breakNext: false,
        terminal: false,
        agent: '',
        model: '',
        pending: new Set()
      };
    }

    function fullPath(path) {
      if (!baseUrl) return path;
      if (/^https?:\/\//i.test(path)) return path;
      return baseUrl + (path.charAt(0) === '/' ? path : '/' + path);
    }

    function resolveGateways() {
      var jsonFn = typeof opts.fetchJson === 'function' ? opts.fetchJson : null;
      var jsonStyle = jsonFn ? (gatewayLooksFetchLike(jsonFn) ? 'fetch' : 'jsonApi') : 'jsonApi';
      if (!jsonFn) {
        var candidates = [window.fetchJson, window.jsonApi, window.pairedFetchJson, window.pairedFetch, window.api];
        for (var i = 0; i < candidates.length; i++) {
          var candidate = candidates[i];
          if (typeof candidate !== 'function') continue;
          jsonFn = candidate;
          if (candidate === window.jsonApi) jsonStyle = 'jsonApi';
          else if (candidate === window.api) jsonStyle = gatewayLooksFetchLike(candidate) ? 'fetch' : 'rawApi';
          else if (candidate === window.pairedFetch) jsonStyle = gatewayLooksFetchLike(candidate) ? 'fetch' : 'rawApi';
          else jsonStyle = gatewayLooksFetchLike(candidate) ? 'fetch' : 'jsonApi';
          break;
        }
      }
      var nativeFetch = typeof window.fetch === 'function' ? window.fetch.bind(window) : null;
      var stream = null;
      function setStream(fn, type) { if (!stream && typeof fn === 'function') stream = { fn: fn, type: type }; }
      setStream(opts.fetch, 'fetch');
      setStream(opts.pairedFetch, 'fetch');
      setStream(opts.streamFetch, 'fetch');
      if (jsonFn) {
        if (typeof jsonFn.fetch === 'function') setStream(jsonFn.fetch.bind(jsonFn), 'fetch');
        if (typeof jsonFn.stream === 'function') setStream(jsonFn.stream.bind(jsonFn), 'fetch');
      }
      if (typeof window.pairedFetch === 'function') setStream(window.pairedFetch, gatewayLooksFetchLike(window.pairedFetch) ? 'fetch' : 'api');
      if (typeof window.api === 'function') setStream(window.api, gatewayLooksFetchLike(window.api) ? 'fetch' : 'api');
      setStream(nativeFetch, 'fetch');
      return { jsonFn: jsonFn, jsonStyle: jsonStyle, nativeFetch: nativeFetch, stream: stream };
    }

    var gateways = resolveGateways();

    function sessionToken() {
      var sources = [opts.getSession, opts.getSessionToken];
      if (typeof opts.session === 'function') sources.push(opts.session);
      if (typeof opts.session === 'string' && opts.session) return opts.session;
      if (typeof opts.sessionToken === 'string' && opts.sessionToken) return opts.sessionToken;
      if (gateways.jsonFn) {
        if (typeof gateways.jsonFn.session === 'string' && gateways.jsonFn.session) return gateways.jsonFn.session;
        if (typeof gateways.jsonFn.sessionToken === 'string' && gateways.jsonFn.sessionToken) return gateways.jsonFn.sessionToken;
        sources.push(gateways.jsonFn.getSession);
        sources.push(gateways.jsonFn.getSessionToken);
      }
      for (var i = 0; i < sources.length; i++) {
        if (typeof sources[i] === 'function') {
          try {
            var value = sources[i]();
            if (typeof value === 'string' && value) return value;
          } catch (_) {}
        }
      }
      return '';
    }

    function makeHeaders(body, accept) {
      var headers = {};
      if (accept) headers['Accept'] = accept;
      if (body !== undefined) headers['Content-Type'] = 'application/json';
      var token = sessionToken();
      if (token) headers['X-Session'] = token;
      return headers;
    }

    async function readResponse(res) {
      var status = typeof res.status === 'number' ? res.status : (res.ok === false ? 0 : 200);
      var ok = typeof res.ok === 'boolean' ? res.ok : (status >= 200 && status < 300);
      var data = null;
      if (typeof res.text === 'function') {
        var text = await res.text();
        if (text) {
          try { data = JSON.parse(text); } catch (_) { data = text; }
        }
      } else if (typeof res.json === 'function') {
        try { data = await res.json(); } catch (_) { data = null; }
      }
      return { ok: ok, status: status, data: data };
    }

    async function adaptGatewayResult(result) {
      if (result === undefined || result === null) return { ok: true, status: 200, data: null };
      if (isResponseLike(result)) return readResponse(result);
      if (result && typeof result === 'object' && typeof result.status === 'number' && Object.prototype.hasOwnProperty.call(result, 'data')) {
        var data = result.data;
        if (typeof data === 'string') {
          var parsed = parseMaybeJson(data);
          if (parsed && typeof parsed === 'object') data = parsed;
        }
        return { ok: result.status >= 200 && result.status < 300, status: result.status, data: data };
      }
      if (typeof result === 'string') {
        var p = parseMaybeJson(result);
        return { ok: true, status: 200, data: p && typeof p === 'object' ? p : result };
      }
      return { ok: true, status: 200, data: result };
    }

    async function requestRaw(method, path, body) {
      var url = fullPath(path);
      var headers = makeHeaders(body, 'application/json');
      try {
        if (gateways.jsonFn) {
          var result;
          if (gateways.jsonStyle === 'fetch') {
            var init = { method: method, headers: headers };
            if (body !== undefined) init.body = JSON.stringify(body);
            result = await gateways.jsonFn(url, init);
          } else if (gateways.jsonStyle === 'rawApi') {
            result = await gateways.jsonFn(method, url, body === undefined ? undefined : JSON.stringify(body), headers);
          } else {
            result = await gateways.jsonFn(method, url, body, headers);
          }
          return await adaptGatewayResult(result);
        }
        if (!gateways.nativeFetch) throw new ApiError('fetch', 0, null);
        var fetchInit = { method: method, headers: headers };
        if (body !== undefined) fetchInit.body = JSON.stringify(body);
        var res = await gateways.nativeFetch(url, fetchInit);
        return await readResponse(res);
      } catch (err) {
        if (err && err.name === 'ApiError') throw err;
        throw new ApiError(networkErrorText(err), err && typeof err.status === 'number' ? err.status : 0, null);
      }
    }

    async function api(method, path, body) {
      var result = await requestRaw(method, path, body);
      if (!result.ok) {
        throw new ApiError(extractError(result.data, result.status), result.status, result.data);
      }
      return result.data;
    }

    function streamHeaders(after) {
      var headers = {
        'Accept': 'text/event-stream',
        'Cache-Control': 'no-cache',
        'Last-Event-ID': String(after)
      };
      var token = sessionToken();
      if (token) headers['X-Session'] = token;
      return headers;
    }

    async function openStream(path, headers, signal) {
      var url = fullPath(path);
      var transport = gateways.stream;
      if (!transport) throw new ApiError('fetch', 0, null);
      var res;
      if (transport.type === 'api') {
        res = await transport.fn('GET', url, undefined, headers);
      } else {
        var init = { method: 'GET', headers: headers };
        if (signal) init.signal = signal;
        res = await transport.fn(url, init);
      }
      if (isResponseLike(res) || (res && typeof res === 'object' && (typeof res.status === 'number' || typeof res.ok === 'boolean') &&
          (res.body || typeof res.text === 'function' || typeof res.json === 'function'))) return res;
      if (res && typeof res === 'object' && typeof res.status === 'number' && Object.prototype.hasOwnProperty.call(res, 'data')) {
        if (res.status >= 200 && res.status < 300) throw new ApiError('stream', res.status, res.data);
        throw new ApiError(extractError(res.data, res.status), res.status, res.data);
      }
      throw new ApiError('stream', 0, null);
    }

    function createAbortController() {
      if (typeof AbortController === 'function') {
        try { return new AbortController(); } catch (_) {}
      }
      return null;
    }

    function parseSseBlock(block) {
      if (!block) return null;
      var lines = block.split(/\r\n|\r|\n/);
      var eventName = '';
      var dataLines = [];
      var id = '';
      for (var i = 0; i < lines.length; i++) {
        var line = lines[i];
        if (!line || line.charAt(0) === ':') continue;
        var colon = line.indexOf(':');
        var field;
        var value;
        if (colon < 0) {
          field = line;
          value = '';
        } else {
          field = line.slice(0, colon);
          value = line.slice(colon + 1);
          if (value.charAt(0) === ' ') value = value.slice(1);
        }
        if (field === 'event') eventName = value;
        else if (field === 'data') dataLines.push(value);
        else if (field === 'id') id = value;
      }
      if (!dataLines.length) return null;
      return { event: eventName || 'message', data: dataLines.join('\n'), id: id };
    }

    // ---- DOM skeleton -----------------------------------------------------

    var panelId = 'mh-panel-' + (++INSTANCE_UID);
    var entryBtn = h('button', {
      type: 'button', class: 'mh-entry', 'aria-label': 'myHarness', 'aria-expanded': 'false',
      onClick: openOverlay
    }, icon('harness'));
    var layer = h('div', { class: 'mh-layer', hidden: true });
    var backdrop = h('div', { class: 'mh-backdrop', onClick: closeOverlay });
    var statusDot = h('i', { class: 'mh-dot' });
    var statusText = h('span', { text: '' });
    var expandBtn = h('button', {
      type: 'button', class: 'mh-icon-btn mh-expand', 'aria-label': '展开', onClick: toggleExpanded
    }, icon('expand'));
    var closeBtn = h('button', {
      type: 'button', class: 'mh-icon-btn', 'aria-label': '关闭', onClick: closeOverlay
    }, icon('close'));
    var header = h('header', { class: 'mh-head' },
      h('div', { class: 'mh-brandmark' }, icon('harness')),
      h('b', { class: 'mh-title', text: 'myHarness' }),
      h('div', { class: 'mh-head-status' }, statusDot, statusText),
      h('div', { class: 'mh-head-actions' }, expandBtn, closeBtn)
    );

    var tabDefs = [
      ['chat', '对话'],
      ['sessions', '会话'],
      ['endpoints', '接口与模型'],
      ['privacy', '数据与权限']
    ];
    var tabButtons = {};
    var tabs = h('nav', { class: 'mh-tabs', 'aria-label': 'myHarness' });
    tabDefs.forEach(function (def) {
      var btn = h('button', {
        type: 'button', class: 'mh-tab', text: def[1],
        onClick: function () { setView(def[0]); }
      });
      tabButtons[def[0]] = btn;
      tabs.appendChild(btn);
    });

    var globalErrorSlot = h('div', { class: 'mh-global-error', hidden: true });

    var agentRow = h('div', { class: 'mh-agentline' });
    var endpointSelect = h('select', {
      class: 'mh-select', 'aria-label': '接口',
      onChange: function (event) {
        state.selectedEndpointId = event.target.value || '';
      }
    });
    var newChatBtn = h('button', {
      type: 'button', class: 'mh-btn small ghost', text: '新对话',
      onClick: function () { createConversation(); }
    });
    var convBar = h('div', { class: 'mh-convbar' },
      h('label', { class: 'mh-inline' }, h('span', { text: '接口' }), endpointSelect),
      newChatBtn
    );
    var chatScroll = h('div', {
      class: 'mh-chat-scroll',
      onScroll: function () {
        state.stickToBottom = (chatScroll.scrollHeight - chatScroll.scrollTop - chatScroll.clientHeight) < 48;
      }
    });
    var composerStatus = h('div', { class: 'mh-status-line mh-composer-status', hidden: true });
    var composerInput = h('textarea', {
      class: 'mh-compose-input', rows: '1', placeholder: '输入问题', 'aria-label': '输入问题'
    });
    composerInput.addEventListener('input', function () {
      state.draftText = composerInput.value;
      syncComposer();
    });
    composerInput.addEventListener('keydown', function (event) {
      if (event.key === 'Enter' && !event.shiftKey && !event.isComposing && event.keyCode !== 229) {
        event.preventDefault();
        sendMessage();
      }
    });
    var sendBtn = h('button', {
      type: 'button', class: 'mh-send', onClick: function () { sendMessage(); }
    }, icon('send'), h('span', { text: '发送' }));
    var stopBtn = h('button', {
      type: 'button', class: 'mh-send stop', hidden: true, onClick: function () { stopRun(); }
    }, icon('stop'), h('span', { text: '停止' }));
    var composer = h('div', { class: 'mh-composer' }, composerInput, sendBtn, stopBtn);
    var chatView = h('section', { class: 'mh-view' },
      agentRow, convBar, composerStatus, chatScroll, composer
    );
    var sessionsView = h('section', { class: 'mh-view', hidden: true });
    var endpointsView = h('section', { class: 'mh-view', hidden: true });
    var privacyView = h('section', { class: 'mh-view', hidden: true });
    var main = h('div', { class: 'mh-main' },
      globalErrorSlot, chatView, sessionsView, endpointsView, privacyView
    );
    var modalSlot = h('div', { class: 'mh-modal-slot' });
    var panel = h('section', {
      class: 'mh-panel', id: panelId, tabindex: '-1', role: 'dialog', 'aria-label': 'myHarness'
    }, header, tabs, main, modalSlot);
    layer.appendChild(backdrop);
    layer.appendChild(panel);
    root.appendChild(entryBtn);
    root.appendChild(layer);

    var refs = {
      entryBtn: entryBtn,
      layer: layer,
      panel: panel,
      statusDot: statusDot,
      statusText: statusText,
      expandBtn: expandBtn,
      globalErrorSlot: globalErrorSlot,
      agentRow: agentRow,
      endpointSelect: endpointSelect,
      newChatBtn: newChatBtn,
      chatScroll: chatScroll,
      composerInput: composerInput,
      composerStatus: composerStatus,
      sendBtn: sendBtn,
      stopBtn: stopBtn,
      chatView: chatView,
      sessionsView: sessionsView,
      endpointsView: endpointsView,
      privacyView: privacyView,
      modalSlot: modalSlot,
      keyInput: null,
      endpointStatusEl: null,
      endpointTestBtn: null,
      endpointSaveBtn: null,
      endpointDeleteBtn: null
    };

    // ---- lifecycle --------------------------------------------------------

    function attachKeyListener() {
      if (keyListenerAttached) return;
      document.addEventListener('keydown', onDocumentKeydown, true);
      keyListenerAttached = true;
    }

    function detachKeyListener() {
      if (!keyListenerAttached) return;
      document.removeEventListener('keydown', onDocumentKeydown, true);
      keyListenerAttached = false;
    }

    function onDocumentKeydown(event) {
      if (!state.overlayOpen) return;
      if (event.key !== 'Escape') return;
      if (state.modal) {
        event.preventDefault();
        event.stopPropagation();
        closeModal();
      } else {
        event.preventDefault();
        event.stopPropagation();
        closeOverlay();
      }
    }

    function applyBodyLock() {
      var narrow = mediaQuery ? mediaQuery.matches : (typeof window.innerWidth === 'number' && window.innerWidth < 900);
      var should = state.overlayOpen && (narrow || state.expanded);
      if (should && !bodyLocked) {
        savedBodyOverflow = document.body.style.overflow;
        document.body.style.overflow = 'hidden';
        bodyLocked = true;
      } else if (!should && bodyLocked) {
        document.body.style.overflow = savedBodyOverflow;
        bodyLocked = false;
      }
    }

    function openOverlay() {
      if (state.overlayOpen) return;
      state.overlayOpen = true;
      state.view = 'chat';
      state.stickToBottom = true;
      state.chatError = '';
      attachKeyListener();
      render();
      try { panel.focus({ preventScroll: true }); } catch (_) { try { panel.focus(); } catch (__) {} }
      if (!state.loaded && !state.loading) loadState();
      else if (state.loaded && !state.runId) loadState({ silent: true });
    }

    function closeOverlay() {
      if (!state.overlayOpen) return;
      if (state.modal) state.modal = null;
      state.overlayOpen = false;
      detachKeyListener();
      render();
      try { entryBtn.focus({ preventScroll: true }); } catch (_) { try { entryBtn.focus(); } catch (__) {} }
    }

    function toggleExpanded() {
      if (mediaQuery && mediaQuery.matches) return;
      state.expanded = !state.expanded;
      applyBodyLock();
      render();
    }

    function destroy() {
      if (destroyed) return;
      destroyed = true;
      state.sseGeneration++;
      detachKeyListener();
      if (state.sseController) {
        try { state.sseController.abort(); } catch (_) {}
        state.sseController = null;
      }
      if (state.sseReader) {
        try { state.sseReader.cancel(); } catch (_) {}
        state.sseReader = null;
      }
      if (state.sseWait) {
        clearTimeout(state.sseWait.timer);
        try { state.sseWait.resolve(); } catch (_) {}
        state.sseWait = null;
      }
      if (timelineFrame) {
        if (timelineFrameIsRaf && typeof cancelAnimationFrame === 'function') cancelAnimationFrame(timelineFrame);
        else clearTimeout(timelineFrame);
        timelineFrame = 0;
      }
      if (bodyLocked) {
        document.body.style.overflow = savedBodyOverflow;
        bodyLocked = false;
      }
      if (mediaQuery) {
        if (mediaQuery.removeEventListener) mediaQuery.removeEventListener('change', applyBodyLock);
        else if (mediaQuery.removeListener) mediaQuery.removeListener(applyBodyLock);
        mediaQuery = null;
      }
      if (refs.keyInput) refs.keyInput.value = '';
      if (entryBtn.parentNode) entryBtn.parentNode.removeChild(entryBtn);
      if (layer.parentNode) layer.parentNode.removeChild(layer);
      if (INSTANCES && INSTANCES.get(root) === instance) INSTANCES.delete(root);
    }

    var instance = { destroy: destroy };
    if (INSTANCES) INSTANCES.set(root, instance);

    if (typeof window.matchMedia === 'function') {
      mediaQuery = window.matchMedia('(max-width: 899px)');
      if (mediaQuery.addEventListener) mediaQuery.addEventListener('change', applyBodyLock);
      else if (mediaQuery.addListener) mediaQuery.addListener(applyBodyLock);
    }

    // ---- state loading ----------------------------------------------------

    function ensureEndpointDraft() {
      if (state.endpointDraft) return;
      state.endpointDraft = state.endpoints.length ? copyEndpointForDraft(state.endpoints[0]) : blankDraft();
    }

    function rememberLastId(runId, id) {
      if (!runId || id === null || id === undefined || id === '') return;
      var next = String(id);
      var current = state.lastIds.get(runId);
      if (current === undefined) {
        state.lastIds.set(runId, next);
        return;
      }
      var cn = Number(current);
      var nn = Number(next);
      if (isFinite(cn) && isFinite(nn)) {
        if (nn > cn) state.lastIds.set(runId, next);
      } else if (current !== next) {
        state.lastIds.set(runId, next);
      }
    }

    function eventKey(ev) {
      return (ev.runId || '') + '|' + ev.id;
    }

    function getRunMap(runId) {
      var map = state.eventsByRun.get(runId);
      if (!map) {
        map = new Map();
        state.eventsByRun.set(runId, map);
      }
      return map;
    }

    function getConvEventMap(convId) {
      var map = state.convEvents.get(convId);
      if (!map) {
        map = new Map();
        state.convEvents.set(convId, map);
      }
      return map;
    }

    function addEventToMaps(ev, fallbackConvId) {
      var runId = ev.runId || '';
      var rmap = getRunMap(runId);
      var key = eventKey(ev);
      if (!rmap.has(key)) rmap.set(key, ev);
      var convId = ev.conversationId || fallbackConvId || '';
      if (convId) {
        var cmap = getConvEventMap(convId);
        if (!cmap.has(key)) cmap.set(key, ev);
      }
      rememberLastId(runId, ev.wireId);
    }

    function applyState(data, options) {
      var rootData = data;
      if (rootData && typeof rootData === 'object' && rootData.state && typeof rootData.state === 'object') rootData = rootData.state;
      if (!rootData || typeof rootData !== 'object') throw new ApiError('state', 0, null);
      var st = rootData;
      if (st.agents !== undefined) {
        var agentNorm = normalizeAgents(st.agents);
        state.agents = agentNorm.list;
        state.autoAgentId = agentNorm.autoId || 'auto';
      }
      if (st.dialects !== undefined) state.dialects = normalizeDialects(st.dialects);
      if (st.endpoints !== undefined) state.endpoints = normalizeEndpoints(st.endpoints);
      if (st.conversations !== undefined) state.conversations = normalizeConversations(st.conversations);
      if (st.activeConversationId !== undefined || st.active_conversation_id !== undefined) {
        state.activeConversationId = asString(st.activeConversationId !== undefined ? st.activeConversationId : st.active_conversation_id);
      }
      if (st.canChat !== undefined) {
        state.canChat = st.canChat === true || st.canChat === 'true' || st.canChat === 1 || st.canChat === '1';
      }
      if (st.permissions !== undefined) state.permissions = normalizePermissions(st.permissions);

      var activeRunId = st.activeRunId !== undefined ? asString(st.activeRunId) : (st.active_run_id !== undefined ? asString(st.active_run_id) : '');
      var runObject = st.run && typeof st.run === 'object' ? st.run : null;
      var preservingLiveConv = (state.runId && state.live && state.live.runId === state.runId) ? state.live.conversationId : '';

      var rawMessages = Array.isArray(st.messages) ? st.messages : [];
      var messages = normalizeMessages(rawMessages);
      var fallbackConv = state.activeConversationId || state.selectedConversationId || options.conversationId || '';
      var grouped = new Map();
      for (var i = 0; i < messages.length; i++) {
        var msg = messages[i];
        var msgConv = msg.conversationId || state.activeConversationId || fallbackConv;
        if (!msgConv) continue;
        if (!grouped.has(msgConv)) grouped.set(msgConv, []);
        grouped.get(msgConv).push(msg);
      }
      if (state.activeConversationId && state.activeConversationId !== preservingLiveConv) {
        state.messagesByConv.set(state.activeConversationId, grouped.get(state.activeConversationId) || []);
      }
      grouped.forEach(function (items, convId) {
        if (convId !== preservingLiveConv) state.messagesByConv.set(convId, items);
      });

      var rawEvents = Array.isArray(st.events) ? st.events : [];
      for (var e = 0; e < rawEvents.length; e++) {
        var ev = normalizeEvent(rawEvents[e], '');
        var evConv = ev.conversationId || state.activeConversationId || fallbackConv;
        addEventToMaps(ev, evConv);
      }

      var convIds = {};
      state.conversations.forEach(function (conv) { convIds[conv.id] = true; });
      var wanted = '';
      if (options.followActive) {
        if (state.activeConversationId && (convIds[state.activeConversationId] || !state.conversations.length)) wanted = state.activeConversationId;
        else if (state.conversations.length) wanted = state.conversations[0].id;
        else if (state.activeConversationId) wanted = state.activeConversationId;
      } else if (!state.selectedConversationId || (state.conversations.length && !convIds[state.selectedConversationId])) {
        if (state.activeConversationId && (convIds[state.activeConversationId] || !state.conversations.length)) wanted = state.activeConversationId;
        else if (state.conversations.length) wanted = state.conversations[0].id;
        else if (state.activeConversationId) wanted = state.activeConversationId;
      }
      if (wanted) state.selectedConversationId = wanted;
      if (!state.selectedConversationId && state.activeConversationId) state.selectedConversationId = state.activeConversationId;

      var epIds = {};
      state.endpoints.forEach(function (ep) { epIds[ep.id] = true; });
      if (!state.selectedEndpointId || !epIds[state.selectedEndpointId]) {
        var convEndpointId = '';
        for (var sc = 0; sc < state.conversations.length; sc++) {
          if (state.conversations[sc].id === state.selectedConversationId) {
            convEndpointId = state.conversations[sc].endpointId || '';
            break;
          }
        }
        if (convEndpointId && epIds[convEndpointId]) state.selectedEndpointId = convEndpointId;
        else state.selectedEndpointId = state.endpoints.length ? state.endpoints[0].id : '';
      }

      if (state.endpointDraft && state.endpointDraft.id) {
        var foundDraft = null;
        for (var f = 0; f < state.endpoints.length; f++) {
          if (state.endpoints[f].id === state.endpointDraft.id) { foundDraft = state.endpoints[f]; break; }
        }
        if (!foundDraft) {
          state.endpointDraft = null;
          state.endpointAdvancedOpen = false;
        } else {
          state.endpointDraft.hasSecret = foundDraft.hasSecret;
        }
      }

      if (state.live && state.live.runId && state.live.terminal) {
        var liveConv = state.live.conversationId;
        var syncedMessages = state.messagesByConv.get(liveConv) || [];
        if (state.activeConversationId === liveConv && syncedMessages.length > 0) {
          state.live = emptyLive();
        }
      }

      var resume = null;
      if (activeRunId && activeRunId !== state.resumeSuppressedRunId && !state.runId && !state.sending) {
        var phase = runObject ? asString(runObject.phase).toUpperCase() : '';
        var activePhases = {
          ROUTING: true, STREAMING: true, AWAITING_TOOL_APPROVAL: true, EXECUTING_TOOLS: true
        };
        if (activePhases[phase]) {
          var runConv = runObject && runObject.conversationId
            ? asString(runObject.conversationId)
            : (state.activeConversationId || state.selectedConversationId || '');
          if (runConv) {
            var resumedLive = emptyLive();
            resumedLive.runId = activeRunId;
            resumedLive.conversationId = runConv;
            resumedLive.agent = runObject && runObject.agent ? asString(runObject.agent) : '';
            if (runObject && runObject.pending && typeof runObject.pending === 'object' && runObject.pending.callId) {
              resumedLive.pending.add(asString(runObject.pending.callId));
            }
            var runMessages = state.messagesByConv.get(runConv) || [];
            if (runMessages.length && runMessages[runMessages.length - 1].role === 'assistant') {
              var lastAssistant = runMessages[runMessages.length - 1];
              if (lastAssistant.text || lastAssistant.reasoning) {
                resumedLive.segments.push({ itemId: '', text: lastAssistant.text, reasoning: lastAssistant.reasoning });
              }
              state.messagesByConv.set(runConv, runMessages.slice(0, runMessages.length - 1));
              runMessages = state.messagesByConv.get(runConv) || [];
            }
            for (var rm = runMessages.length - 1; rm >= 0; rm--) {
              if (runMessages[rm].role === 'user') {
                resumedLive.userText = runMessages[rm].text;
                break;
              }
            }
            state.runId = activeRunId;
            state.runConversationId = runConv;
            state.runStatus = phase === 'AWAITING_TOOL_APPROVAL' ? 'awaiting_approval' : 'running';
            state.connection = 'connecting';
            state.stopping = false;
            state.live = resumedLive;
            if (state.selectedConversationId !== runConv) state.selectedConversationId = runConv;
            var resumedAfter = state.lastIds.get(activeRunId);
            resume = {
              runId: activeRunId,
              after: resumedAfter !== undefined && resumedAfter !== null && resumedAfter !== '' ? resumedAfter : 0,
              convId: runConv
            };
          }
        }
      }

      state.loaded = true;
      state.loading = false;
      state.loadError = '';
      return resume;
    }

    async function loadState(options) {
      var opts2 = options || {};
      var seq = ++state.loadSeq;
      if (!opts2.silent) {
        state.loading = true;
        state.loadError = '';
        render();
      }
      var path = '/api/harness/state';
      if (opts2.conversationId) path += '?conversationId=' + encodeURIComponent(opts2.conversationId);
      try {
        var data = await api('GET', path);
        if (destroyed || seq !== state.loadSeq) return false;
        var resume = applyState(data, opts2);
        if (resume) connectRun(resume.runId, resume.after, resume.convId);
        render();
        return true;
      } catch (err) {
        if (destroyed || seq !== state.loadSeq) return false;
        state.loading = false;
        if (!opts2.silent) {
          state.loadError = errorMessage(err);
          render();
        }
        return false;
      }
    }

    // ---- rendering helpers ------------------------------------------------

    function setView(view) {
      if (state.view === view) return;
      state.view = view;
      if (view === 'endpoints') ensureEndpointDraft();
      if (view === 'chat') {
        state.stickToBottom = true;
        renderTimeline();
      }
      render();
    }

    function syncTabs() {
      tabDefs.forEach(function (def) {
        var btn = tabButtons[def[0]];
        if (btn) btn.className = 'mh-tab' + (state.view === def[0] ? ' on' : '');
      });
    }

    function statusInfo() {
      if (state.loading && !state.loaded) return { text: '正在连接', cls: 'warn' };
      if (state.loadError && !state.loaded) return { text: '连接已断开', cls: 'err' };
      if (state.runId) {
        if (state.stopping) return { text: '正在停止', cls: 'warn' };
        if (state.connection === 'disconnected') return { text: '连接已断开', cls: 'err' };
        if (state.connection === 'connecting') return { text: '正在连接', cls: 'warn' };
        if (state.live && state.live.runId === state.runId && state.live.pending && state.live.pending.size) {
          return { text: '等待确认', cls: 'warn' };
        }
        var runningText = '正在运行';
        if (state.live && state.live.agent) runningText += ' · ' + agentLabel(state.live.agent);
        return { text: runningText, cls: 'ok' };
      }
      if (state.runStatus === 'completed') return { text: '已完成', cls: 'ok' };
      if (state.runStatus === 'failed') return { text: '已失败', cls: 'err' };
      if (state.runStatus === 'cancelled') return { text: '已停止', cls: 'ok' };
      if (state.runStatus === 'connecting') return { text: '正在连接', cls: 'warn' };
      if (state.loadError) return { text: '连接已断开', cls: 'err' };
      if (state.loaded) return { text: '已连接', cls: 'ok' };
      return { text: '正在连接', cls: 'warn' };
    }

    function syncHeader() {
      var info = statusInfo();
      refs.statusDot.className = 'mh-dot' + (info.cls ? ' ' + info.cls : '');
      refs.statusText.textContent = info.text;
    }

    function syncOverlay() {
      refs.layer.hidden = !state.overlayOpen;
      refs.layer.className = 'mh-layer' + (state.expanded ? ' mh-expanded' : '');
      refs.entryBtn.setAttribute('aria-expanded', state.overlayOpen ? 'true' : 'false');
      setChildren(refs.expandBtn, icon(state.expanded ? 'collapse' : 'expand'));
      refs.expandBtn.setAttribute('aria-label', state.expanded ? '收起' : '展开');
      applyBodyLock();
    }

    function errorBanner(text, retry) {
      var span = h('span', { text: String(text) });
      var children = [span];
      if (retry) {
        children.push(h('button', {
          type: 'button', class: 'mh-btn small ghost', text: '重试',
          disabled: state.loading,
          onClick: retry
        }));
      }
      return h('div', { class: 'mh-error' }, children);
    }

    function syncGlobalError() {
      if (!state.loadError) {
        refs.globalErrorSlot.hidden = true;
        setChildren(refs.globalErrorSlot, null);
        return;
      }
      refs.globalErrorSlot.hidden = false;
      setChildren(refs.globalErrorSlot, errorBanner(state.loadError, function () { loadState(); }));
    }

    function resizeComposer() {
      var input = refs.composerInput;
      if (!input || !state.overlayOpen) return;
      input.style.height = 'auto';
      var height = Math.min(Math.max(input.scrollHeight, 44), 132);
      input.style.height = height + 'px';
    }

    function syncComposer() {
      var running = !!state.runId;
      var busy = running || state.sending || state.finishing;
      var unavailable = !state.canChat;
      refs.composerInput.disabled = busy || unavailable || !state.loaded;
      if (refs.composerInput.value !== state.draftText) refs.composerInput.value = state.draftText;
      refs.sendBtn.hidden = running;
      refs.sendBtn.disabled = busy || unavailable || !state.loaded || !String(state.draftText || '').trim();
      refs.stopBtn.hidden = !running;
      refs.stopBtn.disabled = !running || state.stopping || state.sending;
      var showStatus = !state.loaded ? false : unavailable;
      refs.composerStatus.hidden = !showStatus;
      refs.composerStatus.textContent = showStatus ? '不可用' : '';
      resizeComposer();
    }

    function renderChatControls() {
      var locked = !!state.runId || state.finishing || !state.loaded;
      setChildren(refs.agentRow, []);
      var autoBtn = h('button', {
        type: 'button',
        class: 'mh-chip' + (state.selectedAgent === 'auto' ? ' on' : ''),
        text: AUTO_LABEL,
        disabled: locked,
        onClick: function () { selectAgent('auto'); }
      });
      refs.agentRow.appendChild(autoBtn);
      state.agents.forEach(function (agent) {
        var btn = h('button', {
          type: 'button',
          class: 'mh-chip' + (state.selectedAgent === agent.id ? ' on' : ''),
          text: agent.label,
          disabled: locked,
          onClick: function () { selectAgent(agent.id); }
        });
        refs.agentRow.appendChild(btn);
      });

      setChildren(refs.endpointSelect, []);
      if (!state.endpoints.length) {
        refs.endpointSelect.appendChild(h('option', { value: '', text: '未配置接口' }));
      } else {
        state.endpoints.forEach(function (ep) {
          var label = ep.name + (ep.model ? ' · ' + ep.model : '');
          refs.endpointSelect.appendChild(h('option', { value: ep.id, text: label }));
        });
        if (state.selectedEndpointId) refs.endpointSelect.value = state.selectedEndpointId;
        else {
          state.selectedEndpointId = state.endpoints[0].id;
          refs.endpointSelect.value = state.selectedEndpointId;
        }
      }
      refs.endpointSelect.disabled = locked || !state.endpoints.length;
      refs.newChatBtn.disabled = locked || state.creatingConversation;
    }

    function selectAgent(id) {
      if (state.runId || state.finishing) return;
      state.selectedAgent = id || 'auto';
      renderChatControls();
      syncComposer();
    }

    function compareEvents(a, b) {
      if (a.createdAt && b.createdAt && a.createdAt !== b.createdAt) return a.createdAt - b.createdAt;
      if (a.seq !== b.seq) return (a.seq || 0) - (b.seq || 0);
      return String(a.id).localeCompare(String(b.id));
    }

    function foldConversationEvents(convId) {
      var cards = new Map();
      var approvals = new Map();
      var map = state.convEvents.get(convId);
      if (!map) return { cards: [], approvals: [] };
      var events = Array.from(map.values()).sort(compareEvents);
      for (var i = 0; i < events.length; i++) {
        var ev = events[i];
        var p = ev.payload || {};
        var type = ev.type;
        if (type === 'tool_call.started' || type === 'tool_call.delta' || type === 'tool_call.ready' ||
            type === 'tool.approval_required' || type === 'tool.started' || type === 'tool.result') {
          var callId = pickString(asString(p.callId), asString(p.call_id));
          if (!callId) continue;
          var card = cards.get(callId);
          if (!card) {
            card = {
              callId: callId, name: pickString(asString(p.name), asString(p.tool), ''),
              state: 'preparing', args: '', result: '', action: '', target: '', before: '', after: '',
              runId: ev.runId, permission: ''
            };
            cards.set(callId, card);
          }
          if (p.name) card.name = asString(p.name);
          if (p.tool) card.name = asString(p.tool);
          if (p.permission) card.permission = asString(p.permission);
          if (type === 'tool_call.delta') {
            card.args += pickString(asString(p.delta), asString(p.argumentsDelta), '');
          } else if (type === 'tool_call.ready') {
            if (p.arguments !== undefined && p.arguments !== null) {
              card.args = typeof p.arguments === 'string' ? p.arguments : JSON.stringify(p.arguments);
            }
            card.state = 'ready';
          } else if (type === 'tool.approval_required') {
            card.state = 'approval';
            card.action = asString(p.action);
            card.target = asString(p.target);
            card.before = p.before !== undefined && p.before !== null ? p.before : '';
            card.after = p.after !== undefined && p.after !== null ? p.after : '';
            approvals.set(callId, {
              callId: callId, runId: ev.runId, tool: card.name || asString(p.tool),
              action: card.action, target: card.target, before: card.before, after: card.after
            });
          } else if (type === 'tool.started') {
            card.state = 'running';
            approvals.delete(callId);
          } else if (type === 'tool.result') {
            var result = p.result !== undefined ? p.result : p.output;
            card.result = result !== undefined && result !== null ? result : '';
            card.state = toolResultState(result, p.state !== undefined ? p.state : p.status);
            approvals.delete(callId);
          }
        } else if (type === 'run.completed' || type === 'run.failed' || type === 'run.cancelled') {
          var runId = ev.runId;
          var toDelete = [];
          approvals.forEach(function (approval, key) {
            if (approval.runId === runId) toDelete.push(key);
          });
          for (var d = 0; d < toDelete.length; d++) approvals.delete(toDelete[d]);
        }
      }
      return { cards: Array.from(cards.values()), approvals: Array.from(approvals.values()) };
    }

    function renderMessageBubble(message, isLive) {
      var role = message.role === 'user' ? 'user' : 'assistant';
      if (role === 'user') {
        return h('div', { class: 'mh-msg user' },
          h('div', { class: 'mh-msg-body', text: message.text })
        );
      }
      var bodyChildren = [];
      if (message.text) bodyChildren.push(renderMarkdown(message.text));
      if (message.reasoning) {
        bodyChildren.push(h('details', { class: 'mh-reasoning' },
          h('summary', { text: '推理摘要' }),
          h('div', { text: message.reasoning })
        ));
      }
      if (!bodyChildren.length) bodyChildren.push(document.createTextNode(''));
      return h('div', { class: 'mh-msg assistant' },
        h('div', { class: 'mh-msg-avatar' }, icon('harness')),
        h('div', { class: 'mh-msg-body' }, bodyChildren)
      );
    }

    function renderToolCard(card) {
      var stateName = card.state || 'preparing';
      var statusLabel = TOOL_STATE_LABELS[stateName] || stateName;
      var open = stateName === 'failed' || stateName === 'denied' || stateName === 'approval';
      var summary = h('summary', null,
        h('span', { class: 'mh-tool-name', text: card.name || card.callId || 'tool' }),
        h('span', { class: 'mh-tool-state ' + stateName },
          h('i', { class: 'mh-state-dot' }),
          h('span', { text: statusLabel })
        )
      );
      var body = [];
      if (card.args) {
        body.push(h('div', { class: 'mh-kv' },
          h('b', { text: '参数' }),
          h('pre', { class: 'mh-code', text: prettyValue(card.args) })
        ));
      }
      if (card.result !== '' && card.result !== null && card.result !== undefined) {
        body.push(h('div', { class: 'mh-kv' },
          h('b', { text: '结果' }),
          h('pre', { class: 'mh-code', text: prettyValue(card.result) })
        ));
      }
      return h('details', { class: 'mh-tool', open: open },
        summary,
        body.length ? h('div', { class: 'mh-tool-body' }, body) : null
      );
    }

    function renderApprovalCard(approval) {
      var callId = approval.callId;
      var busy = state.decisionBusy.has(callId);
      var sent = state.decisionSent.get(callId);
      var children = [
        h('div', { class: 'mh-approval-title', text: approval.tool || callId })
      ];
      if (approval.action) {
        children.push(h('div', { class: 'mh-kv' }, h('b', { text: '操作' }), h('div', { text: approval.action })));
      }
      if (approval.target) {
        children.push(h('div', { class: 'mh-kv' }, h('b', { text: '目标' }), h('div', { text: approval.target })));
      }
      if (approval.before !== '' && approval.before !== null && approval.before !== undefined) {
        children.push(h('div', { class: 'mh-kv' }, h('b', { text: '当前' }), h('pre', { class: 'mh-code', text: prettyValue(approval.before) })));
      }
      if (approval.after !== '' && approval.after !== null && approval.after !== undefined) {
        children.push(h('div', { class: 'mh-kv' }, h('b', { text: '更改后' }), h('pre', { class: 'mh-code', text: prettyValue(approval.after) })));
      }
      if (sent) {
        var sentText = !sent.allow ? '已拒绝' : (sent.remember ? '已记住' : '已允许');
        children.push(h('div', { class: 'mh-status-line ' + (sent.allow ? 'ok' : 'bad'), text: sentText }));
      } else {
        children.push(h('div', { class: 'mh-actions' },
          h('button', {
            type: 'button', class: 'mh-btn small', text: '允许', disabled: busy,
            onClick: function () { decideTool(callId, true, false); }
          }),
          h('button', {
            type: 'button', class: 'mh-btn small ghost', text: '记住', disabled: busy,
            onClick: function () { decideTool(callId, true, true); }
          }),
          h('button', {
            type: 'button', class: 'mh-btn small ghost', text: '拒绝', disabled: busy,
            onClick: function () { decideTool(callId, false, false); }
          })
        ));
      }
      return h('div', { class: 'mh-approval' }, children);
    }

    function renderTimeline() {
      if (destroyed) return;
      var convId = state.selectedConversationId;
      var serverMessages = (state.messagesByConv.get(convId) || []).slice();
      var live = state.live && state.live.conversationId === convId ? state.live : null;
      var errorText = state.chatError || (state.runError && state.runErrorConversationId === convId ? state.runError : '');
      var fragment = document.createDocumentFragment();
      var renderedCallIds = {};

      if (errorText) fragment.appendChild(errorBanner(errorText, null));

      for (var i = 0; i < serverMessages.length; i++) {
        var msg = serverMessages[i];
        if (msg.role === 'tool') {
          var card = {
            callId: msg.callId, name: msg.toolName || 'tool',
            state: toolResultState(msg.text, ''), args: '', result: msg.text
          };
          if (msg.callId) renderedCallIds[msg.callId] = true;
          fragment.appendChild(renderToolCard(card));
        } else {
          fragment.appendChild(renderMessageBubble(msg, false));
        }
      }

      if (live) {
        if (live.userText) {
          var hasUser = false;
          for (var u = 0; u < serverMessages.length; u++) {
            if (serverMessages[u].role === 'user' && serverMessages[u].text === live.userText) { hasUser = true; break; }
          }
          if (!hasUser) fragment.appendChild(renderMessageBubble({ role: 'user', text: live.userText }, true));
        }
        for (var s = 0; s < live.segments.length; s++) {
          var seg = live.segments[s];
          if (!seg.text && !seg.reasoning) continue;
          fragment.appendChild(renderMessageBubble({ role: 'assistant', text: seg.text, reasoning: seg.reasoning }, true));
        }
      }

      var folded = foldConversationEvents(convId);
      for (var c = 0; c < folded.cards.length; c++) {
        var eventCard = folded.cards[c];
        if (eventCard.callId && renderedCallIds[eventCard.callId]) continue;
        fragment.appendChild(renderToolCard(eventCard));
      }
      for (var a = 0; a < folded.approvals.length; a++) {
        fragment.appendChild(renderApprovalCard(folded.approvals[a]));
      }

      if (!fragment.childNodes.length && !errorText) {
        fragment.appendChild(h('div', { class: 'mh-empty', text: '暂无消息' }));
      }
      setChildren(refs.chatScroll, fragment);
      if (state.stickToBottom) refs.chatScroll.scrollTop = refs.chatScroll.scrollHeight;
    }

    function renderSessionsView() {
      var fragment = document.createDocumentFragment();
      if (state.sessionError) fragment.appendChild(errorBanner(state.sessionError, null));
      var head = h('div', { class: 'mh-page-head' },
        h('h3', { class: 'mh-page-title', text: '会话' }),
        h('div', { class: 'mh-grow' }),
        h('button', {
          type: 'button', class: 'mh-btn small ghost', text: '新对话',
          disabled: !!state.runId || state.finishing || state.creatingConversation || !state.loaded,
          onClick: function () { createConversation(); }
        })
      );
      fragment.appendChild(head);
      if (!state.loaded) {
        fragment.appendChild(h('div', { class: 'mh-empty', text: state.loading ? '正在连接' : '连接已断开' }));
      } else if (!state.conversations.length) {
        fragment.appendChild(h('div', { class: 'mh-empty', text: '暂无会话' }));
      } else {
        var list = h('div', { class: 'mh-list' });
        state.conversations.forEach(function (conv) {
          var metaParts = [];
          if (conv.agent) metaParts.push(agentLabel(conv.agent));
          if (conv.model) metaParts.push(conv.model);
          var time = formatTime(conv.updatedAt);
          if (time) metaParts.push(time);
          var deleteDisabled = !state.loaded || state.deletingConversation === conv.id || (!!state.runId && state.runConversationId === conv.id);
          var main = h('button', {
            type: 'button', class: 'mh-row-main',
            onClick: function () { selectConversation(conv.id); }
          },
            h('b', { text: conv.title || conv.id }),
            h('span', { text: metaParts.join(' · ') })
          );
          var del = h('button', {
            type: 'button', class: 'mh-row-act', 'aria-label': '删除', disabled: deleteDisabled,
            onClick: function () { openModal('deleteConversation', conv.id, conv.title || conv.id); }
          }, icon('trash'));
          list.appendChild(h('div', { class: 'mh-row' + (conv.id === state.selectedConversationId ? ' on' : '') }, main, del));
        });
        fragment.appendChild(list);
      }
      setChildren(refs.sessionsView, h('div', { class: 'mh-page' }, fragment));
    }

    function renderEndpointsView() {
      ensureEndpointDraft();
      var draft = state.endpointDraft;
      var busy = state.endpointSaving || state.endpointTesting || state.endpointDeleting;
      refs.keyInput = null;
      refs.endpointStatusEl = null;
      refs.endpointTestBtn = null;
      refs.endpointSaveBtn = null;
      refs.endpointDeleteBtn = null;

      var page = h('div', { class: 'mh-page' });
      if (state.endpointError) page.appendChild(errorBanner(state.endpointError, null));

      var chipRow = h('div', { class: 'mh-chip-row' });
      state.endpoints.forEach(function (ep) {
        var chip = h('button', {
          type: 'button',
          class: 'mh-chip' + (draft.id === ep.id ? ' on' : ''),
          text: ep.name || ep.model || ep.id,
          disabled: busy,
          onClick: function () { selectEndpointDraft(ep.id); }
        });
        chipRow.appendChild(chip);
      });
      chipRow.appendChild(h('button', {
        type: 'button', class: 'mh-chip' + (!draft.id ? ' on' : ''), text: '添加接口',
        disabled: busy, onClick: openNewEndpointDraft
      }));
      page.appendChild(chipRow);

      var dialectOptions = state.dialects.slice();
      var hasDraftDialect = false;
      for (var d = 0; d < dialectOptions.length; d++) if (dialectOptions[d].id === draft.dialect) hasDraftDialect = true;
      if (!hasDraftDialect) dialectOptions.push({ id: draft.dialect, label: dialectLabel(draft.dialect) });

      function field(labelText, control, full, badgeText) {
        var labelChildren = [document.createTextNode(labelText)];
        if (badgeText) labelChildren.push(h('span', { class: 'mh-badge', text: badgeText }));
        return h('label', { class: 'mh-field' + (full ? ' full' : '') },
          h('span', { class: 'mh-field-label' }, labelChildren),
          control
        );
      }

      var dialectSelect = h('select', {
        class: 'mh-select',
        onChange: function (event) { draft.dialect = event.target.value; clearEndpointStatus(); }
      });
      dialectOptions.forEach(function (item) {
        dialectSelect.appendChild(h('option', { value: item.id, text: item.label }));
      });
      dialectSelect.value = draft.dialect;

      var nameInput = h('input', {
        class: 'mh-input', type: 'text', value: draft.name,
        onInput: function (event) { draft.name = event.target.value; clearEndpointStatus(); }
      });
      var modelInput = h('input', {
        class: 'mh-input', type: 'text', value: draft.model,
        onInput: function (event) { draft.model = event.target.value; clearEndpointStatus(); }
      });
      var urlInput = h('input', {
        class: 'mh-input', type: 'text', inputmode: 'url', autocapitalize: 'off', spellcheck: 'false',
        value: draft.baseUrl,
        onInput: function (event) { draft.baseUrl = event.target.value; clearEndpointStatus(); }
      });
      var keyInput = h('input', {
        class: 'mh-input', type: 'password', autocomplete: 'new-password', autocapitalize: 'off', spellcheck: 'false',
        value: '',
        onInput: function () { clearEndpointStatus(); }
      });
      refs.keyInput = keyInput;

      var reasoningSelect = h('select', {
        class: 'mh-select',
        onChange: function (event) { draft.reasoning = event.target.value; clearEndpointStatus(); }
      });
      REASONING_LEVELS.forEach(function (item) {
        reasoningSelect.appendChild(h('option', { value: item.id, text: item.label }));
      });
      reasoningSelect.value = draft.reasoning;

      var mappingInput = h('input', {
        class: 'mh-input', type: 'text', autocapitalize: 'off', spellcheck: 'false',
        value: draft.reasoningMapping,
        onInput: function (event) { draft.reasoningMapping = event.target.value; clearEndpointStatus(); }
      });
      var deploymentInput = h('input', {
        class: 'mh-input', type: 'text', value: draft.azureDeployment,
        onInput: function (event) { draft.azureDeployment = event.target.value; clearEndpointStatus(); }
      });
      var versionInput = h('input', {
        class: 'mh-input', type: 'text', value: draft.azureApiVersion,
        onInput: function (event) { draft.azureApiVersion = event.target.value; clearEndpointStatus(); }
      });
      var headerInput = h('input', {
        class: 'mh-input', type: 'text', autocapitalize: 'off', spellcheck: 'false',
        value: draft.secretHeaderName,
        onInput: function (event) { draft.secretHeaderName = event.target.value; clearEndpointStatus(); }
      });
      var prefixInput = h('input', {
        class: 'mh-input', type: 'text', autocapitalize: 'off', spellcheck: 'false',
        value: draft.secretPrefix,
        onInput: function (event) { draft.secretPrefix = event.target.value; clearEndpointStatus(); }
      });
      var headersInput = h('textarea', {
        class: 'mh-textarea', rows: '4', autocapitalize: 'off', spellcheck: 'false',
        onInput: function (event) { draft.extraHeadersText = event.target.value; clearEndpointStatus(); }
      });
      headersInput.value = draft.extraHeadersText;

      var testBtn = h('button', {
        type: 'button', class: 'mh-btn small', text: '测试连接',
        disabled: busy || !state.loaded || !draft.id,
        onClick: function () { testEndpoint(); }
      });
      var saveBtn = h('button', {
        type: 'button', class: 'mh-btn small ghost', text: '保存接口',
        disabled: busy || !state.loaded,
        onClick: function () { saveEndpoint(); }
      });
      var deleteBtn = h('button', {
        type: 'button', class: 'mh-btn small danger', text: '删除接口',
        disabled: busy || !state.loaded || !draft.id,
        onClick: function () { openModal('deleteEndpoint', draft.id, draft.name || draft.id); }
      });
      refs.endpointTestBtn = testBtn;
      refs.endpointSaveBtn = saveBtn;
      refs.endpointDeleteBtn = deleteBtn;

      var statusEl = h('div', {
        class: 'mh-status-line' + (state.endpointStatusKind ? ' ' + state.endpointStatusKind : ''),
        text: state.endpointStatus
      });
      if (!state.endpointStatus) statusEl.hidden = true;
      refs.endpointStatusEl = statusEl;

      var advanced = h('div', { class: 'mh-field full' },
        h('details', {
          class: 'mh-details',
          open: state.endpointAdvancedOpen,
          onToggle: function (event) { state.endpointAdvancedOpen = !!event.target.open; }
        },
          h('summary', { text: '高级参数' }),
          h('div', { class: 'mh-form' },
            field('鉴权头', headerInput, false, null),
            field('鉴权前缀', prefixInput, false, null),
            field('自定义请求头', headersInput, true, null)
          )
        )
      );

      var form = h('div', { class: 'mh-form' },
        field('接口类型', dialectSelect, false, null),
        field('名称', nameInput, false, null),
        field('模型', modelInput, false, null),
        field('Base URL', urlInput, true, null),
        field('密钥', keyInput, true, draft.hasSecret ? '已保存' : null),
        field('推理级别', reasoningSelect, false, null),
        field('推理映射', mappingInput, false, null),
        field('部署名称', deploymentInput, false, null),
        field('接口版本', versionInput, false, null),
        advanced,
        h('div', { class: 'mh-field full' },
          h('div', { class: 'mh-actions' }, testBtn, saveBtn, draft.id ? deleteBtn : null),
          statusEl
        )
      );
      page.appendChild(form);
      setChildren(refs.endpointsView, page);
    }

    function clearEndpointStatus() {
      if (!state.endpointStatus && !state.endpointError) return;
      state.endpointStatus = '';
      state.endpointStatusKind = '';
      state.endpointError = '';
      if (refs.endpointStatusEl) {
        refs.endpointStatusEl.textContent = '';
        refs.endpointStatusEl.hidden = true;
      }
    }

    function setEndpointStatus(text, kind) {
      state.endpointStatus = text || '';
      state.endpointStatusKind = kind || '';
      if (refs.endpointStatusEl) {
        refs.endpointStatusEl.textContent = state.endpointStatus;
        refs.endpointStatusEl.className = 'mh-status-line' + (kind ? ' ' + kind : '');
        refs.endpointStatusEl.hidden = !state.endpointStatus;
      }
    }

    function syncEndpointButtons() {
      var busy = state.endpointSaving || state.endpointTesting || state.endpointDeleting;
      var draft = state.endpointDraft;
      if (refs.endpointTestBtn) refs.endpointTestBtn.disabled = busy || !state.loaded || !draft || !draft.id;
      if (refs.endpointSaveBtn) refs.endpointSaveBtn.disabled = busy || !state.loaded;
      if (refs.endpointDeleteBtn) refs.endpointDeleteBtn.disabled = busy || !state.loaded || !draft || !draft.id;
    }

    function renderPrivacyView() {
      var page = h('div', { class: 'mh-page' });
      page.appendChild(h('div', { class: 'mh-page-head' }, h('h3', { class: 'mh-page-title', text: '数据与权限' })));
      if (state.privacyError) page.appendChild(errorBanner(state.privacyError, null));
      var list = h('div', { class: 'mh-perm-list' });
      state.permissions.forEach(function (perm) {
        var checkbox = h('input', {
          type: 'checkbox', checked: !!perm.granted, 'aria-label': perm.label,
          disabled: !state.loaded || state.privacyBusy.has(perm.category),
          onChange: function (event) { togglePermission(perm.category, event.target.checked); }
        });
        list.appendChild(h('div', { class: 'mh-perm' },
          h('span', { text: perm.label }),
          h('label', { class: 'mh-switch' }, checkbox, h('i'))
        ));
      });
      page.appendChild(list);
      setChildren(refs.privacyView, page);
    }

    function renderModal() {
      if (!state.modal) {
        setChildren(refs.modalSlot, null);
        return;
      }
      var isConversation = state.modal.type === 'deleteConversation';
      var title = isConversation ? '删除会话' : '删除接口';
      var cancelBtn = h('button', {
        type: 'button', class: 'mh-btn small ghost', text: '取消',
        disabled: state.modalBusy,
        onClick: closeModal
      });
      var confirmBtn = h('button', {
        type: 'button', class: 'mh-btn small danger', text: '删除',
        disabled: state.modalBusy,
        onClick: confirmModal
      });
      var card = h('div', {
        class: 'mh-modal-card', role: 'dialog', 'aria-modal': 'true', 'aria-label': title
      },
        h('div', { class: 'mh-modal-title', text: title }),
        state.modal.name ? h('div', { class: 'mh-modal-name', text: state.modal.name }) : null,
        h('div', { class: 'mh-modal-actions' }, cancelBtn, confirmBtn)
      );
      var overlay = h('div', {
        class: 'mh-modal',
        onClick: function (event) {
          if (event.target === overlay && !state.modalBusy) closeModal();
        }
      }, card);
      setChildren(refs.modalSlot, overlay);
    }

    function render() {
      if (destroyed) return;
      syncOverlay();
      syncHeader();
      syncTabs();
      syncGlobalError();
      refs.chatView.hidden = state.view !== 'chat';
      refs.sessionsView.hidden = state.view !== 'sessions';
      refs.endpointsView.hidden = state.view !== 'endpoints';
      refs.privacyView.hidden = state.view !== 'privacy';
      if (state.view === 'chat') {
        renderChatControls();
        renderTimeline();
      } else if (state.view === 'sessions') {
        renderSessionsView();
      } else if (state.view === 'endpoints') {
        renderEndpointsView();
      } else if (state.view === 'privacy') {
        renderPrivacyView();
      }
      syncComposer();
      renderModal();
    }

    function scheduleTimelineRender() {
      if (timelineFrame) return;
      var run = function () {
        timelineFrame = 0;
        timelineFrameIsRaf = false;
        if (destroyed) return;
        syncHeader();
        if (state.view === 'chat') {
          renderTimeline();
          syncComposer();
        }
      };
      if (typeof requestAnimationFrame === 'function') {
        timelineFrameIsRaf = true;
        timelineFrame = requestAnimationFrame(run);
      } else {
        timelineFrameIsRaf = false;
        timelineFrame = setTimeout(run, 16);
      }
    }

    function scheduleRunRender() {
      scheduleTimelineRender();
    }

    // ---- actions ----------------------------------------------------------

    function agentIdForRequest() {
      return state.selectedAgent === 'auto' ? (state.autoAgentId || 'auto') : state.selectedAgent;
    }

    function extractConversationId(data) {
      if (!data || typeof data !== 'object') return '';
      if (data.id !== undefined && data.id !== null && data.id !== '') return String(data.id);
      if (data.conversationId !== undefined && data.conversationId !== null && data.conversationId !== '') return String(data.conversationId);
      if (data.conversation && typeof data.conversation === 'object') {
        if (data.conversation.id !== undefined && data.conversation.id !== null && data.conversation.id !== '') return String(data.conversation.id);
      }
      return '';
    }

    function extractRunId(data) {
      if (!data || typeof data !== 'object') return '';
      if (data.runId !== undefined && data.runId !== null && data.runId !== '') return String(data.runId);
      if (data.run_id !== undefined && data.run_id !== null && data.run_id !== '') return String(data.run_id);
      if (data.id !== undefined && data.id !== null && data.id !== '') return String(data.id);
      if (data.run && typeof data.run === 'object' && data.run.id !== undefined && data.run.id !== null) return String(data.run.id);
      return '';
    }

    async function createConversation() {
      if (state.runId || state.finishing || state.creatingConversation || !state.loaded) return;
      state.creatingConversation = true;
      state.chatError = '';
      state.sessionError = '';
      state.runStatus = 'idle';
      state.runError = '';
      render();
      try {
        var data = await api('POST', '/api/harness/conversations', { agentId: agentIdForRequest() });
        if (destroyed) return;
        var newId = extractConversationId(data);
        await loadState({ silent: true, followActive: true });
        if (destroyed) return;
        if (newId) {
          state.selectedConversationId = newId;
          state.activeConversationId = state.activeConversationId || newId;
        } else if (state.activeConversationId) {
          state.selectedConversationId = state.activeConversationId;
        }
        state.view = 'chat';
        state.stickToBottom = true;
      } catch (err) {
        if (destroyed) return;
        state.chatError = errorMessage(err);
        state.sessionError = state.chatError;
      } finally {
        if (!destroyed) {
          state.creatingConversation = false;
          render();
        }
      }
    }

    function selectConversation(id) {
      if (!id) return;
      state.selectedConversationId = id;
      state.view = 'chat';
      state.chatError = '';
      state.sessionError = '';
      state.stickToBottom = true;
      if (!state.runId) {
        state.runStatus = 'idle';
        state.runError = '';
        state.runErrorConversationId = '';
      }
      var conv = null;
      for (var i = 0; i < state.conversations.length; i++) {
        if (state.conversations[i].id === id) { conv = state.conversations[i]; break; }
      }
      if (conv && conv.agent) {
        if (conv.agent === 'auto') state.selectedAgent = 'auto';
        else if (AGENT_LABELS[conv.agent]) state.selectedAgent = conv.agent;
        else if (state.agents.some(function (a) { return a.id === conv.agent; })) state.selectedAgent = conv.agent;
      }
      if (conv && conv.endpointId) {
        var endpointExists = state.endpoints.some(function (ep) { return ep.id === conv.endpointId; });
        if (endpointExists) state.selectedEndpointId = conv.endpointId;
      }
      render();
      if (state.activeConversationId !== id) {
        loadState({ silent: true, conversationId: id });
      }
    }

    function appendLiveText(kind, text, itemId) {
      if (text === null || text === undefined) return;
      var value = String(text);
      if (!value) return;
      var live = state.live;
      var last = live.segments.length ? live.segments[live.segments.length - 1] : null;
      if (!last || live.breakNext || (itemId && last.itemId && itemId !== last.itemId)) {
        last = { itemId: itemId || '', text: '', reasoning: '' };
        live.segments.push(last);
        live.breakNext = false;
      }
      if (itemId && !last.itemId) last.itemId = itemId;
      if (kind === 'reasoning') last.reasoning += value;
      else last.text += value;
    }

    function applyRunEvent(ev) {
      var p = ev.payload || {};
      var live = state.live;
      if (!live || live.runId !== ev.runId) return false;
      switch (ev.type) {
        case 'run.started':
          if (p.agent) live.agent = asString(p.agent);
          if (p.model) live.model = asString(p.model);
          if (state.runStatus === 'connecting') state.runStatus = 'running';
          return false;
        case 'agent.selected':
          if (p.agent) live.agent = asString(p.agent);
          return false;
        case 'text.delta':
          appendLiveText('text', p.text, p.itemId !== undefined && p.itemId !== null ? String(p.itemId) : '');
          if (state.runStatus === 'connecting' || state.runStatus === 'awaiting_approval') state.runStatus = 'running';
          return false;
        case 'reasoning.delta':
          appendLiveText('reasoning', p.text, '');
          if (state.runStatus === 'connecting' || state.runStatus === 'awaiting_approval') state.runStatus = 'running';
          return false;
        case 'tool_call.started':
        case 'tool_call.delta':
        case 'tool_call.ready':
          live.breakNext = true;
          if (state.runStatus === 'connecting' || state.runStatus === 'awaiting_approval') state.runStatus = 'running';
          return false;
        case 'tool.approval_required': {
          live.breakNext = true;
          var pendingId = pickString(asString(p.callId), asString(p.call_id));
          if (pendingId) live.pending.add(pendingId);
          state.runStatus = 'awaiting_approval';
          return false;
        }
        case 'tool.started':
        case 'tool.result': {
          live.breakNext = true;
          var doneId = pickString(asString(p.callId), asString(p.call_id));
          if (doneId) live.pending.delete(doneId);
          if (state.runStatus === 'awaiting_approval' || state.runStatus === 'connecting') state.runStatus = 'running';
          return false;
        }
        case 'run.completed':
          finishRun(ev.runId, 'completed', '');
          return true;
        case 'run.failed':
          finishRun(ev.runId, 'failed', eventErrorMessage(p));
          return true;
        case 'run.cancelled':
          finishRun(ev.runId, 'cancelled', '');
          return true;
        default:
          return false;
      }
    }

    function receiveRunEvent(ev, fallbackConvId) {
      var runId = ev.runId || state.runId || '';
      if (!ev.runId) ev.runId = runId;
      var rmap = getRunMap(runId);
      var key = eventKey(ev);
      if (rmap.has(key)) return false;
      rmap.set(key, ev);
      var convId = ev.conversationId || fallbackConvId || state.runConversationId || state.selectedConversationId || '';
      if (convId) {
        var cmap = getConvEventMap(convId);
        if (!cmap.has(key)) cmap.set(key, ev);
      }
      rememberLastId(runId, ev.wireId);
      var terminal = false;
      if (runId === state.runId && state.live && state.live.runId === runId) {
        terminal = applyRunEvent(ev);
      }
      if (!terminal) scheduleRunRender();
      return terminal;
    }

    function finishRun(runId, status, errorText) {
      if (state.runId !== runId) return;
      var convId = state.runConversationId;
      state.runId = '';
      state.runStatus = status;
      state.runError = errorText || '';
      state.runErrorConversationId = errorText ? convId : '';
      state.connection = 'idle';
      state.stopping = false;
      if (state.live && state.live.runId === runId) {
        state.live.terminal = true;
        if (state.live.pending) state.live.pending.clear();
      }
      state.finishing = true;
      render();
      finalizeRun(runId, convId);
    }

    async function finalizeRun(runId, convId) {
      var ok = await loadState({ silent: true, conversationId: convId });
      if (destroyed) return;
      if (state.live && state.live.runId === runId) {
        var msgs = state.messagesByConv.get(convId) || [];
        var synced = ok && (state.activeConversationId === convId || msgs.length > 0);
        if (synced) state.live = emptyLive();
      }
      if (!state.runId) {
        state.finishing = false;
        render();
      }
    }

    function finishAfterStreamFailure(runId, message) {
      if (state.runId !== runId) return;
      var convId = state.runConversationId;
      state.runId = '';
      state.runStatus = 'failed';
      state.runError = message || '连接已断开';
      state.runErrorConversationId = convId;
      state.connection = 'disconnected';
      state.stopping = false;
      state.resumeSuppressedRunId = runId;
      if (state.live && state.live.runId === runId) {
        state.live.terminal = true;
        if (state.live.pending) state.live.pending.clear();
      }
      state.finishing = true;
      render();
      finalizeRun(runId, convId);
    }

    async function stopRun() {
      if (!state.runId || state.stopping) return;
      var runId = state.runId;
      state.stopping = true;
      state.chatError = '';
      render();
      try {
        await api('POST', '/api/harness/runs/stop', { runId: runId });
        if (destroyed) return;
        if (state.runId !== runId) return;
      } catch (err) {
        if (destroyed) return;
        state.stopping = false;
        state.chatError = errorMessage(err);
      }
      render();
    }

    function decideTool(callId, allow, remember) {
      if (!callId || state.decisionBusy.has(callId) || state.decisionSent.has(callId)) return;
      state.decisionBusy.add(callId);
      state.chatError = '';
      renderTimeline();
      api('POST', '/api/harness/tools/decision', {
        callId: callId, allow: !!allow, remember: !!remember
      }).then(function () {
        if (destroyed) return;
        state.decisionBusy.delete(callId);
        state.decisionSent.set(callId, { allow: !!allow, remember: !!remember });
        if (state.live && state.live.pending) state.live.pending.delete(callId);
        renderTimeline();
        syncHeader();
        syncComposer();
      }).catch(function (err) {
        if (destroyed) return;
        state.decisionBusy.delete(callId);
        state.chatError = errorMessage(err);
        renderTimeline();
        syncHeader();
        syncComposer();
      });
    }

    async function ensureConversationForSend() {
      if (state.selectedConversationId) return state.selectedConversationId;
      var data = await api('POST', '/api/harness/conversations', { agentId: agentIdForRequest() });
      var id = extractConversationId(data);
      if (!id) {
        await loadState({ silent: true, followActive: true });
        id = state.activeConversationId || state.selectedConversationId;
      }
      if (!id) throw new ApiError('conversationId', 0, null);
      state.selectedConversationId = id;
      return id;
    }

    async function sendMessage() {
      var text = String(state.draftText || '').trim();
      if (!text || state.runId || state.sending || state.finishing || !state.canChat || !state.loaded) return;
      state.sending = true;
      state.chatError = '';
      state.runError = '';
      state.runErrorConversationId = '';
      state.runStatus = 'connecting';
      state.connection = 'connecting';
      state.stopping = false;
      render();
      try {
        var convId = await ensureConversationForSend();
        if (destroyed) return;
        var payload = {
          conversationId: convId,
          agentId: agentIdForRequest(),
          text: text
        };
        if (state.selectedEndpointId) payload.endpointId = state.selectedEndpointId;
        var data = await api('POST', '/api/harness/runs', payload);
        if (destroyed) return;
        var runId = extractRunId(data);
        if (!runId) throw new ApiError('runId', 0, null);
        state.sending = false;
        state.draftText = '';
        if (refs.composerInput) refs.composerInput.value = '';
        state.runId = runId;
        state.runConversationId = convId;
        state.runStatus = 'running';
        state.connection = 'connecting';
        state.stopping = false;
        state.live = {
          runId: runId,
          conversationId: convId,
          userText: text,
          segments: [],
          breakNext: false,
          terminal: false,
          agent: state.selectedAgent === 'auto' ? '' : state.selectedAgent,
          model: '',
          pending: new Set()
        };
        var lastId = state.lastIds.get(runId);
        var startAfter = lastId !== undefined && lastId !== null && lastId !== '' ? lastId : 0;
        state.stickToBottom = true;
        connectRun(runId, startAfter, convId);
        render();
      } catch (err) {
        if (destroyed) return;
        state.sending = false;
        state.runStatus = 'idle';
        state.connection = 'idle';
        state.chatError = errorMessage(err);
        render();
      }
    }

    // ---- SSE --------------------------------------------------------------

    function drainSseBuffer(buffer, onEvent) {
      var result = buffer;
      while (true) {
        var match = /(?:\r?\n){2}/.exec(result);
        if (!match) break;
        var block = result.slice(0, match.index);
        result = result.slice(match.index + match[0].length);
        if (onEvent(block)) break;
      }
      return result;
    }

    async function readStreamError(res) {
      var status = 0;
      var data = null;
      try {
        status = typeof res.status === 'number' ? res.status : 0;
        if (typeof res.text === 'function') {
          var text = await res.text();
          if (text) {
            try { data = JSON.parse(text); } catch (_) { data = text; }
          }
        }
      } catch (_) {}
      return new ApiError(extractError(data, status), status, data);
    }

    function delayReconnect(ms) {
      return new Promise(function (resolve) {
        var wait = { timer: 0, resolve: resolve };
        wait.timer = setTimeout(function () {
          if (state.sseWait === wait) state.sseWait = null;
          resolve();
        }, ms);
        state.sseWait = wait;
      });
    }

    async function connectRun(runId, initialAfter, convId) {
      var after = initialAfter;
      var attempt = 0;
      var generation = ++state.sseGeneration;
      var terminal = false;
      while (!destroyed && state.runId === runId && !terminal && generation === state.sseGeneration) {
        state.connection = 'connecting';
        scheduleRunRender();
        var controller = createAbortController();
        state.sseController = controller;
        var reader = null;
        try {
          var path = '/api/harness/events?runId=' + encodeURIComponent(runId) + '&after=' + encodeURIComponent(String(after));
          var headers = streamHeaders(after);
          var res = await openStream(path, headers, controller ? controller.signal : undefined);
          if (destroyed || generation !== state.sseGeneration) {
            try { if (res && res.body && typeof res.body.cancel === 'function') res.body.cancel(); } catch (_) {}
            return;
          }
          if (!res || !res.ok || !res.body || typeof res.body.getReader !== 'function') {
            throw await readStreamError(res || {});
          }
          state.connection = 'connected';
          attempt = 0;
          scheduleRunRender();
          reader = res.body.getReader();
          state.sseReader = reader;
          var decoder = makeDecoder();
          var buffer = '';
          while (!terminal) {
            var chunk = await reader.read();
            if (destroyed || generation !== state.sseGeneration) return;
            if (chunk.done) break;
            if (chunk.value) buffer += decoder.decode(chunk.value, { stream: true });
            buffer = drainSseBuffer(buffer, function (blockText) {
              var sse = parseSseBlock(blockText);
              if (!sse) return false;
              if (sse.event !== 'harness' && sse.event !== 'message') return false;
              var raw = sse.data.trim();
              if (!raw || raw === '[DONE]') return false;
              var parsed = parseMaybeJson(raw);
              if (!parsed || typeof parsed !== 'object') return false;
              var ev = normalizeEvent(parsed, sse.id);
              if (!ev.runId) ev.runId = runId;
              if (ev.wireId === '' && sse.id) {
                ev.wireId = String(sse.id);
                ev.id = ev.wireId;
              }
              if (ev.wireId !== '') {
                after = ev.wireId;
                rememberLastId(runId, ev.wireId);
              }
              var done = receiveRunEvent(ev, convId);
              if (done) {
                terminal = true;
                return true;
              }
              return false;
            });
            if (state.stickToBottom && state.view === 'chat') {
              scheduleRunRender();
            }
          }
          if (terminal) return;
          if (destroyed || generation !== state.sseGeneration) return;
          if (state.runId !== runId) return;
          state.connection = 'disconnected';
          scheduleRunRender();
          await delayReconnect(800);
          continue;
        } catch (err) {
          if (destroyed || generation !== state.sseGeneration) return;
          if (terminal || state.runId !== runId) return;
          var status = err && typeof err.status === 'number' ? err.status : 0;
          if (status === 401 || status === 403 || status === 404 || status === 422) {
            finishAfterStreamFailure(runId, errorMessage(err));
            return;
          }
          if (status >= 400 && status < 500 && status !== 408 && status !== 429) {
            finishAfterStreamFailure(runId, errorMessage(err));
            return;
          }
          state.connection = 'disconnected';
          scheduleRunRender();
          var wait = [800, 1600, 3200, 5000][Math.min(attempt, 3)];
          attempt++;
          await delayReconnect(wait);
          continue;
        } finally {
          if (reader) {
            try {
              if (terminal || destroyed || generation !== state.sseGeneration || state.runId !== runId) reader.cancel();
            } catch (_) {}
            try { reader.releaseLock(); } catch (_) {}
          }
          if (state.sseReader === reader) state.sseReader = null;
          if (state.sseController === controller) state.sseController = null;
        }
      }
    }

    // ---- endpoint & privacy actions ---------------------------------------

    function selectEndpointDraft(id) {
      if (state.endpointSaving || state.endpointTesting || state.endpointDeleting) return;
      var ep = null;
      for (var i = 0; i < state.endpoints.length; i++) {
        if (state.endpoints[i].id === id) { ep = state.endpoints[i]; break; }
      }
      if (!ep) return;
      state.endpointDraft = copyEndpointForDraft(ep);
      state.endpointError = '';
      state.endpointStatus = '';
      state.endpointStatusKind = '';
      if (refs.keyInput) refs.keyInput.value = '';
      render();
    }

    function openNewEndpointDraft() {
      if (state.endpointSaving || state.endpointTesting || state.endpointDeleting) return;
      state.endpointDraft = blankDraft();
      state.endpointError = '';
      state.endpointStatus = '';
      state.endpointStatusKind = '';
      if (refs.keyInput) refs.keyInput.value = '';
      render();
    }

    async function testEndpoint() {
      if (!state.endpointDraft || !state.endpointDraft.id || state.endpointTesting || state.endpointSaving || state.endpointDeleting) return;
      state.endpointTesting = true;
      state.endpointError = '';
      setEndpointStatus('', '');
      syncEndpointButtons();
      try {
        var data = await api('POST', '/api/harness/endpoints/test', { id: state.endpointDraft.id });
        if (destroyed) return;
        state.endpointTesting = false;
        var ok = data && data.ok === true;
        var err = data && data.error !== undefined && data.error !== null ? String(data.error) : '';
        if (ok) setEndpointStatus('连接通过', 'ok');
        else setEndpointStatus(err || '失败', 'bad');
      } catch (err) {
        if (destroyed) return;
        state.endpointTesting = false;
        setEndpointStatus(errorMessage(err), 'bad');
      }
      syncEndpointButtons();
    }

    async function saveEndpoint() {
      if (!state.endpointDraft || state.endpointSaving || state.endpointTesting || state.endpointDeleting) return;
      var keyInput = refs.keyInput;
      var apiKey = keyInput ? keyInput.value : '';
      if (keyInput) keyInput.value = '';
      var profile;
      try {
        profile = draftToProfile(state.endpointDraft);
      } catch (err) {
        state.endpointError = errorMessage(err);
        render();
        return;
      }
      var body = {
        id: profile.id,
        name: profile.name,
        dialect: profile.dialect,
        baseUrl: profile.baseUrl,
        model: profile.model,
        reasoning: profile.reasoning,
        azureDeployment: profile.azureDeployment,
        azureApiVersion: profile.azureApiVersion,
        reasoningMapping: profile.reasoningMapping,
        secretHeaderName: profile.secretHeaderName,
        secretPrefix: profile.secretPrefix,
        extraHeaders: profile.extraHeaders
      };
      if (apiKey) body.apiKey = apiKey;
      var beforeIds = {};
      state.endpoints.forEach(function (ep) { beforeIds[ep.id] = true; });
      state.endpointSaving = true;
      state.endpointError = '';
      setEndpointStatus('', '');
      syncEndpointButtons();
      var savedId = profile.id;
      try {
        var data = await api('POST', '/api/harness/endpoints/save', body);
        apiKey = '';
        if (destroyed) return;
        var savedRaw = data && typeof data === 'object'
          ? (data.endpoint && typeof data.endpoint === 'object' ? data.endpoint : data)
          : null;
        var returnedId = savedRaw ? pickString(asString(savedRaw.id), asString(savedRaw.endpointId)) : '';
        if (returnedId) savedId = returnedId;
        state.endpointSaving = false;
        await loadState({ silent: true });
        if (destroyed) return;
        if (!savedId) {
          var added = state.endpoints.filter(function (ep) { return !beforeIds[ep.id]; });
          if (added.length) savedId = added[0].id;
        }
        var found = null;
        for (var i = 0; i < state.endpoints.length; i++) {
          if (state.endpoints[i].id === savedId) { found = state.endpoints[i]; break; }
        }
        if (found) {
          state.endpointDraft = copyEndpointForDraft(found);
          state.selectedEndpointId = found.id;
        } else if (state.endpointDraft) {
          state.endpointDraft.id = savedId;
          state.endpointDraft.hasSecret = !!(savedRaw && (savedRaw.hasSecret === true || savedRaw.has_secret === true));
          if (savedId) state.selectedEndpointId = savedId;
        }
        if (refs.keyInput) refs.keyInput.value = '';
        setEndpointStatus('已保存', 'ok');
        render();
      } catch (err) {
        state.endpointSaving = false;
        var msg = errorMessage(err);
        if (apiKey) msg = redactSecret(msg, apiKey);
        apiKey = '';
        state.endpointError = msg;
        if (!destroyed) render();
      } finally {
        apiKey = '';
      }
    }

    function togglePermission(category, granted) {
      if (!category || state.privacyBusy.has(category) || !state.loaded) return;
      var perm = null;
      for (var i = 0; i < state.permissions.length; i++) {
        if (state.permissions[i].category === category) { perm = state.permissions[i]; break; }
      }
      if (!perm) return;
      var previous = perm.granted;
      perm.granted = !!granted;
      state.privacyBusy.add(category);
      state.privacyError = '';
      renderPrivacyView();
      api('POST', '/api/harness/permissions', { category: category, granted: !!granted }).then(function (data) {
        if (destroyed) return;
        state.privacyBusy.delete(category);
        if (data && typeof data === 'object' && (data.readGrants || data.historyCollection !== undefined || data.permissions !== undefined || Array.isArray(data))) {
          state.permissions = normalizePermissions(data);
        } else {
          perm.granted = !!granted;
        }
        if (state.view === 'privacy') renderPrivacyView();
      }).catch(function (err) {
        if (destroyed) return;
        state.privacyBusy.delete(category);
        perm.granted = previous;
        state.privacyError = errorMessage(err);
        if (state.view === 'privacy') renderPrivacyView();
      });
    }

    function openModal(type, id, name) {
      state.modal = { type: type, id: id, name: name || '' };
      state.modalBusy = false;
      renderModal();
    }

    function closeModal() {
      if (state.modalBusy) return;
      state.modal = null;
      renderModal();
    }

    async function confirmModal() {
      if (!state.modal || state.modalBusy) return;
      var modal = state.modal;
      state.modalBusy = true;
      renderModal();
      try {
        if (modal.type === 'deleteConversation') {
          state.deletingConversation = modal.id;
          await api('POST', '/api/harness/conversations/delete', { id: modal.id });
          if (destroyed) return;
          state.modal = null;
          state.modalBusy = false;
          state.deletingConversation = '';
          state.messagesByConv.delete(modal.id);
          state.convEvents.delete(modal.id);
          if (state.live && state.live.conversationId === modal.id) state.live = emptyLive();
          if (state.selectedConversationId === modal.id) state.selectedConversationId = '';
          await loadState({ silent: true, followActive: state.selectedConversationId === modal.id || !state.selectedConversationId });
          if (destroyed) return;
          render();
        } else if (modal.type === 'deleteEndpoint') {
          state.endpointDeleting = true;
          await api('POST', '/api/harness/endpoints/delete', { id: modal.id });
          if (destroyed) return;
          state.modal = null;
          state.modalBusy = false;
          state.endpointDeleting = false;
          state.endpointStatus = '';
          state.endpointStatusKind = '';
          state.endpointError = '';
          await loadState({ silent: true });
          if (destroyed) return;
          if (state.endpointDraft && state.endpointDraft.id === modal.id) state.endpointDraft = null;
          if (state.selectedEndpointId === modal.id) state.selectedEndpointId = '';
          ensureEndpointDraft();
          render();
        }
      } catch (err) {
        if (destroyed) return;
        state.modal = null;
        state.modalBusy = false;
        state.deletingConversation = '';
        state.endpointDeleting = false;
        if (modal.type === 'deleteConversation') {
          state.sessionError = errorMessage(err);
          state.chatError = state.sessionError;
        } else {
          state.endpointError = errorMessage(err);
        }
        render();
      }
    }

    // boot
    render();
    loadState();

    return instance;
  }

  window.MyHarness = window.MyHarness || {};
  window.MyHarness.mount = mount;
})();
