(function () {
  'use strict';

  const $ = (id) => document.getElementById(id);
  const METHODS = ['get', 'post', 'put', 'patch', 'delete', 'head', 'options', 'trace'];
  const UUID_IN_JSON = /"([^"\\]+)"(\s*:\s*)"([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})"/gi;

  // ---------- storage (private windows can block it) ----------
  const store = {
    get(key, fallback) {
      try { return localStorage.getItem('docs.' + key) ?? fallback; } catch { return fallback; }
    },
    set(key, value) {
      try { localStorage.setItem('docs.' + key, value); } catch { /* preference just isn't kept */ }
    },
  };

  // ---------- UUID ----------
  // crypto.randomUUID only exists on https and localhost; getRandomValues works everywhere.
  function uuid(version) {
    const bytes = crypto.getRandomValues(new Uint8Array(16));
    if (version === '7') {
      let time = Date.now();
      for (let i = 5; i >= 0; i--) {
        bytes[i] = time % 256;
        time = Math.floor(time / 256);
      }
    }
    bytes[6] = (bytes[6] & 0x0f) | (Number(version) << 4);
    bytes[8] = (bytes[8] & 0x3f) | 0x80;
    const hex = Array.from(bytes, (b) => b.toString(16).padStart(2, '0')).join('');
    return hex.replace(/^(.{8})(.{4})(.{4})(.{4})(.{12})$/, '$1-$2-$3-$4-$5');
  }

  // Values sent to the API always use the standard format; only the version follows the panel.
  const newUuid = () => uuid($('uuid-version').value);

  function formattedUuid() {
    let value = newUuid();
    if ($('uuid-plain').checked) value = value.replaceAll('-', '');
    return $('uuid-upper').checked ? value.toUpperCase() : value;
  }

  // ---------- toast and clipboard ----------
  let toastTimer;
  function toast(message) {
    $('toast').textContent = message;
    $('toast').classList.add('on');
    clearTimeout(toastTimer);
    toastTimer = setTimeout(() => $('toast').classList.remove('on'), 2600);
  }

  async function copy(text, message) {
    try {
      await navigator.clipboard.writeText(text);
    } catch {
      // Fallback for http on another host, where the clipboard API is missing.
      const area = document.createElement('textarea');
      area.value = text;
      document.body.append(area);
      area.select();
      const copied = document.execCommand('copy');
      area.remove();
      if (!copied) return toast('O navegador bloqueou a cópia: ' + text);
    }
    toast(message);
  }

  function quickUuid() {
    const value = formattedUuid();
    copy(value, 'Copiado: ' + value);
  }

  // ---------- UUID panel ----------
  function renderUuids() {
    const count = Math.min(100, Math.max(1, Number($('uuid-count').value) || 1));
    $('uuid-count').value = count;
    $('uuid-list').replaceChildren(...Array.from({ length: count }, () => {
      const value = formattedUuid();
      const button = document.createElement('button');
      button.type = 'button';
      button.textContent = value;
      button.title = 'Copiar';
      button.addEventListener('click', () => copy(value, 'Copiado: ' + value));
      const item = document.createElement('li');
      item.append(button);
      return item;
    }));
  }

  function togglePanel(open) {
    $('uuid-panel').hidden = !open;
    $('uuid-open').setAttribute('aria-expanded', String(open));
    if (open) {
      if (!$('uuid-list').children.length) renderUuids();
      $('uuid-generate').focus();
    } else {
      $('uuid-open').focus();
    }
  }

  $('uuid-version').value = store.get('uuid.version', '4');
  $('uuid-upper').checked = store.get('uuid.upper', 'false') === 'true';
  $('uuid-plain').checked = store.get('uuid.plain', 'false') === 'true';
  for (const id of ['uuid-version', 'uuid-upper', 'uuid-plain']) {
    $(id).addEventListener('change', (event) => {
      const input = event.target;
      store.set(id.replace('-', '.'), input.type === 'checkbox' ? input.checked : input.value);
      renderUuids();
    });
  }
  $('uuid-quick').addEventListener('click', quickUuid);
  $('uuid-open').addEventListener('click', () => togglePanel($('uuid-panel').hidden));
  $('uuid-close').addEventListener('click', () => togglePanel(false));
  $('uuid-generate').addEventListener('click', renderUuids);
  $('uuid-count').addEventListener('change', renderUuids);
  $('uuid-copy-all').addEventListener('click', () => {
    const values = Array.from($('uuid-list').children, (item) => item.textContent);
    copy(values.join('\n'), values.length + ' UUIDs copiados');
  });

  // ---------- theme ----------
  const prefersDark = matchMedia('(prefers-color-scheme: dark)');
  function applyTheme() {
    const choice = $('theme').value;
    document.documentElement.dataset.theme = choice !== 'auto' ? choice : prefersDark.matches ? 'dark' : 'light';
  }
  $('theme').value = store.get('theme', 'auto');
  if (!$('theme').value) $('theme').value = 'auto';
  applyTheme();
  prefersDark.addEventListener('change', applyTheme);
  $('theme').addEventListener('change', () => {
    store.set('theme', $('theme').value);
    applyTheme();
  });

  // ---------- service health ----------
  async function checkHealth() {
    if (document.hidden) return;
    let status = 'DOWN';
    let label = 'sem resposta';
    try {
      const body = await (await fetch('../actuator/health', { cache: 'no-store' })).json();
      status = body.status;
      label = status === 'UP' ? 'no ar' : 'com problema (' + status + ')';
    } catch { /* keeps "sem resposta" */ }
    $('health').dataset.status = status;
    $('health').textContent = label;
  }
  checkHealth();
  setInterval(checkHealth, 30000);
  document.addEventListener('visibilitychange', checkHealth);

  // ---------- Swagger UI ----------
  function notice(title, text) {
    const heading = document.createElement('h2');
    const paragraph = document.createElement('p');
    heading.textContent = title;
    paragraph.textContent = text;
    $('notice').replaceChildren(heading, paragraph);
    $('notice').hidden = false;
  }

  if (!window.SwaggerUIBundle) {
    notice('O Swagger UI não carregou', 'Confira se springdoc.swagger-ui.enabled não está como false no application.yaml.');
    return;
  }

  // Every typed word must appear in the method, path, summary, operationId or tag.
  function filterOperations(taggedOps, phrase) {
    const words = String(phrase).toLowerCase().split(/\s+/).filter(Boolean);
    return taggedOps
      .map((group, tag) => group.update('operations', (operations) => operations.filter((op) => {
        const details = op.get('operation');
        const text = [op.get('method'), op.get('path'), details.get('summary'), details.get('operationId'), tag]
          .join(' ').toLowerCase();
        return words.every((word) => text.includes(word));
      })))
      .filter((group) => group.get('operations').size > 0);
  }

  function uuidPlugin(system) {
    const h = system.React.createElement;

    return {
      fn: { opsFilter: filterOperations },
      components: {
        // The search box lives in the top bar.
        FilterContainer: () => null,

        // Swagger UI looks up "JsonSchema_<type>_<format>", so this handles every UUID parameter.
        JsonSchema_string_uuid: (props) => {
          const TextInput = props.getComponent('JsonSchema_string');
          return h('div', { className: 'uuid-field' },
            h(TextInput, props),
            !props.disabled && h('button', {
              type: 'button',
              className: 'btn',
              title: 'Preencher com um UUID novo',
              onClick: () => props.onChange(newUuid()),
            }, 'Gerar'));
        },
      },
      wrapComponents: {
        // Adds one button per UUID found in the JSON body, plus one that renews them all.
        RequestBodyEditor: (Original) => (props) => {
          const text = typeof props.value === 'string' ? props.value : props.defaultValue || '';
          const fields = Array.from(text.matchAll(UUID_IN_JSON), (match) => match[1]);
          const renew = (target) => {
            let index = 0;
            props.onChange(text.replace(UUID_IN_JSON, (match, key, colon) =>
              target === undefined || index++ === target ? `"${key}"${colon}"${newUuid()}"` : match));
          };
          return h('div', null,
            fields.length > 0 && h('div', { className: 'uuid-body', role: 'group', 'aria-label': 'UUIDs do corpo' },
              h('button', { type: 'button', className: 'btn primary', onClick: () => renew() }, 'Gerar todos os UUIDs'),
              fields.map((key, i) => {
                const repeated = fields.filter((other) => other === key).length > 1;
                const position = fields.slice(0, i + 1).filter((other) => other === key).length;
                return h('button', { type: 'button', className: 'btn', key: i, onClick: () => renew(i) },
                  repeated ? `${key} ${position}` : key);
              })),
            h(Original, props));
        },
      },
    };
  }

  const ui = window.SwaggerUIBundle({
    url: '../v3/api-docs',
    dom_id: '#swagger-ui',
    presets: [window.SwaggerUIBundle.presets.apis],
    plugins: [uuidPlugin],
    layout: 'BaseLayout',
    filter: true,
    deepLinking: true,
    tryItOutEnabled: true,
    persistAuthorization: true,
    displayRequestDuration: true,
    requestSnippetsEnabled: true,
    defaultModelsExpandDepth: 0,
    operationsSorter: (a, b) =>
      a.get('path').localeCompare(b.get('path')) || METHODS.indexOf(a.get('method')) - METHODS.indexOf(b.get('method')),
    tagsSorter: 'alpha',
    validatorUrl: null,
    onComplete() {
      const info = ui.specSelectors.info();
      $('api-title').textContent = info.get('title') || 'API';
      $('api-version').textContent = info.get('version') || '';
      document.title = $('api-title').textContent + ' · Docs';
      if (!ui.specSelectors.taggedOperations().size) {
        notice('Nenhum endpoint ainda', 'Assim que o primeiro @RestController existir, ele aparece aqui.');
        document.body.classList.add('empty');
      }
    },
  });

  // ---------- search ----------
  $('search').addEventListener('input', () => {
    const phrase = $('search').value.trim();
    ui.layoutActions.updateFilter(phrase || true);
    if (phrase && !filterOperations(ui.specSelectors.taggedOperations(), phrase).size) {
      notice('Nada encontrado', `Nenhum endpoint corresponde a "${phrase}".`);
    } else if (!document.body.classList.contains('empty')) {
      $('notice').hidden = true;
    }
  });

  // ---------- expand / collapse ----------
  let expanded = false;
  $('toggle-all').addEventListener('click', () => {
    expanded = !expanded;
    ui.specSelectors.taggedOperations().forEach((group, tag) => {
      ui.layoutActions.show(['operations-tag', tag], true);
      group.get('operations').forEach((op) => {
        // Same id Swagger UI uses for each card; springdoc always fills operationId.
        const id = op.getIn(['operation', '__originalOperationId']) || op.getIn(['operation', 'operationId']) || op.get('id');
        ui.layoutActions.show(['operations', tag, id], expanded);
      });
    });
    $('toggle-all').textContent = expanded ? 'Recolher tudo' : 'Expandir tudo';
  });

  // ---------- keyboard ----------
  document.addEventListener('keydown', (event) => {
    if (event.key === 'Escape' && !$('uuid-panel').hidden) return togglePanel(false);
    const typing = event.target.closest('input, textarea, select, [contenteditable]');
    if (typing || event.ctrlKey || event.metaKey || event.altKey) return;
    if (event.key === '/') {
      event.preventDefault();
      $('search').focus();
    } else if (event.key.toLowerCase() === 'u') {
      quickUuid();
    }
  });
})();
