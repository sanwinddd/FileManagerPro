// access_logger.js — 完整访问日志扩展 v2.1
/* {
  "id": "access_logger",
  "name": "完整访问日志",
  "version": "2.1",
  "description": "完整记录文件操作，并提供可刷新、可清空、可点开的日志界面",
  "author": "示例扩展",
  "icon": "📝",
  "settings": [
    {"key":"max_lines","label":"最大日志行数","type":"number","default":500},
    {"key":"log_dirs","label":"记录目录切换","type":"boolean","default":false},
    {"key":"log_color","label":"日志颜色","type":"select","default":"#A5D6A7","options":["#A5D6A7","#80CBC4","#FFD740","#CE93D8"]}
  ]
} */

// @hook on_file_open
// @hook on_file_save
// @hook on_file_created
// @hook on_file_deleted
// @hook on_file_renamed
// @hook on_file_copy
// @hook on_file_move
// @hook on_dir_change

var EXT_ID = 'access_logger';
var LOG_PATH = ExtAPI.get_storage_root() + '/access_log.txt';
var MAX_LINES = ExtAPI.get_setting(EXT_ID, 'max_lines', 500);
var LOG_DIRS = ExtAPI.get_setting(EXT_ID, 'log_dirs', false);
var LOG_COLOR = ExtAPI.get_setting(EXT_ID, 'log_color', '#A5D6A7');

function on_extension_enabled() {
  ExtAPI.register_page('访问日志', renderAccessLogPage);
  ExtAPI.register_toolbar('查看访问日志', '📝', function() {
    ExtAPI.open_page();
  });
  ExtAPI.register_context_menu(
    '📝 查看访问日志',
    function(path) { _show_log(); },
    function(path, isDir) { return true; }
  );
  ExtAPI.register_context_menu(
    '🗑️ 清空访问日志',
    function(path) { _clear_log(); },
    function(path, isDir) { return true; }
  );
}

function readLogLines() {
  var content = ExtAPI.file_exists(LOG_PATH) ? ExtAPI.read_file(LOG_PATH) : '';
  return content.split('\n').filter(function(line) { return line.trim() !== ''; });
}

function renderAccessLogPage() {
  var lines = readLogLines();
  var visible = lines.slice(Math.max(0, lines.length - 80)).reverse();
  return {
    status: LOG_PATH,
    sections: [
      { type: 'info', title: '访问日志', desc: '共 ' + lines.length + ' 条记录，显示最近 ' + visible.length + ' 条。' },
      {
        type: 'actions',
        buttons: [
          { label: '刷新', fn: 'refreshAccessLog', style: 'primary' },
          { label: '清空', fn: 'clearAccessLog', style: 'danger' }
        ]
      },
      {
        type: 'list',
        title: '最近记录',
        empty: '日志为空',
        items: visible.map(function(line) {
          var tag = line.indexOf(']') > 0 ? line.substring(line.indexOf('['), line.indexOf(']') + 1) : 'LOG';
          return {
            label: line,
            sub: tag,
            icon: '📝',
            fn: 'showLogLine',
            args: [line]
          };
        })
      }
    ]
  };
}

function refreshAccessLog(inputState) {
  return { refresh: true, toast: '日志已刷新' };
}

function clearAccessLog(inputState) {
  _clear_log();
  return { refresh: true, toast: '访问日志已清空' };
}

function showLogLine(line, inputState) {
  return { dialog: { title: '日志详情', message: line } };
}

function _log(type, path) {
  var timestamp = new Date().toISOString().replace('T', ' ').substring(0, 19);
  var line = timestamp + ' [' + type + '] ' + path;
  var lines = readLogLines();
  if (lines.length >= MAX_LINES) {
    lines = lines.slice(lines.length - MAX_LINES + 1);
  }
  lines.push(line);
  ExtAPI.write_file(LOG_PATH, lines.join('\n') + '\n');
  ExtAPI.log(EXT_ID, type + ': ' + path.split('/').pop(), LOG_COLOR);
}

function _show_log() {
  var lines = readLogLines();
  ExtAPI.show_toast('📝 共 ' + lines.length + ' 条日志', 2.0);
  var start = Math.max(0, lines.length - 10);
  for (var i = start; i < lines.length; i++) {
    ExtAPI.log(EXT_ID, lines[i], LOG_COLOR);
  }
}

function _clear_log() {
  ExtAPI.write_file(LOG_PATH, '');
  ExtAPI.log(EXT_ID, '日志已清空', '#FFA726');
}

function on_file_open(path) { _log('OPEN', path); }
function on_file_save(path) { _log('SAVE', path); }
function on_file_created(path) { _log('NEW ', path); }
function on_file_deleted(path) { _log('DEL ', path); }
function on_file_renamed(oldPath, newPath) { _log('REN ', oldPath.split('/').pop() + ' → ' + newPath.split('/').pop()); }
function on_file_copy(src, dst) { _log('CPY ', src.split('/').pop() + ' → ' + dst.split('/').pop()); }
function on_file_move(src, dst) { _log('MOV ', src.split('/').pop() + ' → ' + dst.split('/').pop()); }
function on_dir_change(path) {
  if (LOG_DIRS) _log('DIR ', path);
}
