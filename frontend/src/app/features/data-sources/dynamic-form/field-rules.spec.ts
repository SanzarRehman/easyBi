import { POSTGRES_FIELDS, REST_FIELDS, REST_TABLE_FIELDS, field } from '../testing/connection-fixtures';
import { initialValue, initialValues, isBlank, secretStates, toPayload, validate, visibleNames } from './field-rules';

describe('field rules', () => {
  describe('initial values', () => {
    it('take stored settings, else defaults, in the shape each input needs', () => {
      const values = initialValues(POSTGRES_FIELDS, { host: 'db', includeSchemas: ['a', 'b'] });
      expect(values['host']).toBe('db');
      expect(values['port']).toBe('5432');
      expect(values['sslMode']).toBe('prefer');
      expect(values['includeSchemas']).toBe('a\nb');
      expect(values['password']).toBe('');
      expect(values['database']).toBe('');
    });

    it('cover every kind', () => {
      expect(initialValue(field({ name: 'b', kind: 'boolean', defaultValue: true }), undefined)).toBeTrue();
      expect(initialValue(field({ name: 'b', kind: 'boolean' }), 'true')).toBeTrue();
      expect(initialValue(field({ name: 'b', kind: 'boolean' }), null)).toBeFalse();
      expect(initialValue(field({ name: 'l', kind: 'list' }), 'x')).toBe('x');
      expect(initialValue(field({ name: 'l', kind: 'list' }), 5)).toBe('');
      expect(initialValue(field({ name: 'k', kind: 'keyvalue' }), { A: '1', B: null })).toEqual([
        { key: 'A', value: '1' },
        { key: 'B', value: '' },
      ]);
      expect(initialValue(field({ name: 'k', kind: 'keyvalue' }), ['x'])).toEqual([]);
      expect(initialValue(field({ name: 'f', kind: 'file' }), 'ignored')).toBeNull();
      expect(initialValue(field({ name: 't', kind: 'textarea' }), null)).toBe('');
    });

    it('stored secrets are kept, missing ones must be typed', () => {
      expect(secretStates(REST_FIELDS, { token: true })).toEqual({ token: { stored: true, mode: 'keep' }, apiKey: { stored: false, mode: 'change' } });
      expect(secretStates(REST_FIELDS)).toEqual({ token: { stored: false, mode: 'change' }, apiKey: { stored: false, mode: 'change' } });
    });

    it('isBlank treats empty text, empty rows and null as blank', () => {
      expect(isBlank(null)).toBeTrue();
      expect(isBlank('  ')).toBeTrue();
      expect(isBlank([{ key: ' ', value: '' }])).toBeTrue();
      expect(isBlank([{ key: 'a', value: '' }])).toBeFalse();
      expect(isBlank(false)).toBeFalse();
    });
  });

  describe('showWhen', () => {
    it('shows a field when the controlling field (or its default) has one of the values', () => {
      const values = initialValues(REST_FIELDS);
      expect(visibleNames(REST_FIELDS, values).has('token')).toBeFalse();
      expect(visibleNames(REST_FIELDS, { ...values, authType: 'BEARER' }).has('token')).toBeTrue();
      expect(visibleNames(REST_FIELDS, { ...values, authType: 'API_KEY' }).has('apiKey')).toBeTrue();
      // Blank select falls back to the default.
      expect(visibleNames(REST_TABLE_FIELDS, { method: '' }).has('body')).toBeFalse();
      expect(visibleNames(REST_TABLE_FIELDS, { method: 'POST' }).has('body')).toBeTrue();
    });

    it('a field depending on a hidden field is hidden too; booleans compare as text', () => {
      const fields = [
        field({ name: 'mode', kind: 'select', options: [{ value: 'A', label: 'A' }] }),
        field({ name: 'flag', kind: 'boolean', showWhen: { field: 'mode', equals: ['A'] } }),
        field({ name: 'extra', showWhen: { field: 'flag', equals: ['true'] } }),
      ];
      expect([...visibleNames(fields, { mode: '', flag: true })]).toEqual(['mode']);
      expect([...visibleNames(fields, { mode: 'A', flag: true })]).toEqual(['mode', 'flag', 'extra']);
      expect([...visibleNames(fields, { mode: 'A', flag: false })]).toEqual(['mode', 'flag']);
    });
  });

  describe('validate', () => {
    it('requires required visible fields unless they have a default', () => {
      const errors = validate(POSTGRES_FIELDS, initialValues(POSTGRES_FIELDS));
      expect(Object.keys(errors).sort()).toEqual(['database', 'host', 'username']);
      expect(errors['host']).toBe('Host is required.');
      expect(validate(POSTGRES_FIELDS, { ...initialValues(POSTGRES_FIELDS), sslMode: '' })['sslMode']).toBeUndefined();
    });

    it('checks whole numbers and min/max', () => {
      const values = { ...initialValues(POSTGRES_FIELDS), host: 'h', database: 'd', username: 'u' };
      expect(validate(POSTGRES_FIELDS, { ...values, port: '1.5' })['port']).toBe('Enter a whole number.');
      expect(validate(POSTGRES_FIELDS, { ...values, port: '70000' })['port']).toBe('Enter a number from 1 to 65535.');
      expect(validate([field({ name: 'n', kind: 'number', min: 2 })], { n: '1' })['n']).toBe('Enter 2 or more.');
      expect(validate([field({ name: 'n', kind: 'number', max: 2 })], { n: '3' })['n']).toBe('Enter 2 or less.');
      expect(validate(POSTGRES_FIELDS, values)).toEqual({});
    });

    it('checks select values, key-value rows, long text and files', () => {
      const sel = field({ name: 's', kind: 'select', options: [{ value: 'a', label: 'A' }], label: 'Mode' });
      expect(validate([sel], { s: 'zz' })['s']).toBe('Choose one of the mode options.');
      const kv = field({ name: 'h', kind: 'keyvalue' });
      expect(validate([kv], { h: [{ key: '', value: 'x' }] })['h']).toBe('Every entry needs a name.');
      expect(validate([kv], { h: [{ key: 'a', value: '1' }, { key: 'a', value: '2' }] })['h']).toBe('Names must be unique.');
      expect(validate([kv], { h: [{ key: 'a', value: '1\n2' }] })['h']).toBe('Values must fit on one line.');
      expect(validate([field({ name: 't' })], { t: 'x'.repeat(4001) })['t']).toBe('This is too long.');
      const file = field({ name: 'f', kind: 'file', required: true });
      expect(validate([file], { f: null })['f']).toBe('Choose a file.');
      expect(validate([file], { f: new File(['x'], 'a.csv') })['f']).toBeUndefined();
    });

    it('secrets: a kept stored secret is fine; a cleared required one or a missing new one is not', () => {
      const values = { ...initialValues(REST_FIELDS), baseUrl: 'https://x', authType: 'BEARER' };
      expect(validate(REST_FIELDS, values, { token: { stored: true, mode: 'keep' } })).toEqual({});
      expect(validate(REST_FIELDS, values, { token: { stored: true, mode: 'clear' } })['token']).toContain('enter a new value or keep');
      expect(validate(REST_FIELDS, values, { token: { stored: true, mode: 'change' } })['token']).toBe('Enter the token.');
      expect(validate(REST_FIELDS, values, { token: { stored: false, mode: 'change' } })['token']).toBe('Enter the token.');
      expect(validate(REST_FIELDS, { ...values, token: 'x'.repeat(4001) }, {})['token']).toBe('This is too long.');
      const optional = field({ name: 'pw', kind: 'password', secret: true });
      expect(validate([optional], { pw: '' }, { pw: { stored: true, mode: 'clear' } })).toEqual({});
      // Hidden secrets are not validated.
      expect(validate(REST_FIELDS, { ...values, authType: 'NONE' })).toEqual({});
    });
  });

  describe('toPayload', () => {
    it('puts visible settings in config (converted) and never secrets or files', () => {
      const fields = [...POSTGRES_FIELDS, field({ name: 'file', kind: 'file' }), field({ name: 'on', kind: 'boolean' }), field({ name: 'body', kind: 'textarea' })];
      const values = { ...initialValues(fields), host: ' db ', database: 'd', username: 'u', password: 'pw', includeSchemas: 'a\n\n b ', file: new File(['x'], 'x.csv'), body: '{ }' };
      const payload = toPayload(fields, values, secretStates(fields));
      expect(payload.config).toEqual({ host: 'db', port: 5432, database: 'd', username: 'u', sslMode: 'prefer', includeSchemas: ['a', 'b'], maxConnections: 4, on: false, body: '{ }' });
      expect(payload.secrets).toEqual({ password: 'pw' });
      expect(payload.clearSecrets).toEqual([]);
      expect('password' in payload.config).toBeFalse();
    });

    it('leaves out blank values, hidden fields and empty lists or rows; key-value rows become an object', () => {
      const values = { ...initialValues(REST_FIELDS), baseUrl: 'https://x', token: 'hidden', headers: [{ key: 'X-A', value: '1' }, { key: ' ', value: '' }] };
      const payload = toPayload(REST_FIELDS, values, secretStates(REST_FIELDS));
      expect(payload.config).toEqual({ baseUrl: 'https://x', authType: 'NONE', headers: { 'X-A': '1' } });
      expect(payload.secrets).toEqual({});
      expect(toPayload(POSTGRES_FIELDS, { includeSchemas: '' }).config['includeSchemas']).toBeUndefined();
      expect(toPayload(REST_FIELDS, { baseUrl: 'u', headers: [] }).config['headers']).toBeUndefined();
    });

    it('stored secrets: kept ones stay out, changed ones are sent, cleared ones are listed', () => {
      const values = { ...initialValues(REST_FIELDS), baseUrl: 'u', authType: 'BEARER', token: 'new' };
      expect(toPayload(REST_FIELDS, values, { token: { stored: true, mode: 'keep' } }).secrets).toEqual({});
      expect(toPayload(REST_FIELDS, values, { token: { stored: true, mode: 'change' } }).secrets).toEqual({ token: 'new' });
      const cleared = toPayload(REST_FIELDS, { ...values, token: '' }, { token: { stored: true, mode: 'clear' } });
      expect(cleared.clearSecrets).toEqual(['token']);
      expect(cleared.secrets).toEqual({});
      expect(toPayload(REST_FIELDS, { ...values, token: '' }, { token: { stored: true, mode: 'change' } }).secrets).toEqual({});
    });
  });
});
