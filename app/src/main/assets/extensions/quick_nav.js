// quick_nav.js — 快捷导航扩展 v1.1
/* {
  "id": "quick_nav",
  "name": "快捷导航",
  "version": "1.1",
  "description": "为常用路径添加右键菜单快捷跳转，并提供可点击的扩展界面",
  "author": "示例扩展",
  "icon": "⚡",
  "settings": [
    {"key":"show_termux","label":"显示 Termux 路径","type":"boolean","default":true},
    {"key":"extra_path","label":"额外路径","type":"text","default":"","placeholder":"/sdcard/MyFolder"}
  ]
} */

// @hook on_context_menu

var EXT_ID = 'quick_nav';

function getQuickPaths() {
  var paths = [
    { label: '下载目录', path: ExtAPI.get_storage_root() + '/Download' },
    { label: '相机照片', path: ExtAPI.get_storage_root() + '/DCIM' },
    { label: '音乐目录', path: ExtAPI.get_storage_root() + '/Music' },
    { label: '文档目录', path: ExtAPI.get_storage_root() + '/Documents' },
    { label: 'Termux 家目录', path: '/data/data/com.termux/files/home' }
  ];
  if (!ExtAPI.get_setting(EXT_ID, 'show_termux', true)) {
    paths = paths.filter(function(item) { return item.label.indexOf('Termux') < 0; });
  }
  var extra = ExtAPI.get_setting(EXT_ID, 'extra_path', '');
  if (extra) paths.push({ label: '自定义路径', path: extra });
  return paths;
}

function on_extension_enabled() {
  ExtAPI.register_page('快捷导航', renderQuickNavPage);
  ExtAPI.register_toolbar('快捷导航', '⚡', function() {
    ExtAPI.open_page();
  });

  var paths = getQuickPaths();
  for (var i = 0; i < paths.length; i++) {
    registerPath(paths[i].label, paths[i].path);
  }
  ExtAPI.log(EXT_ID, '已注册 ' + paths.length + ' 个快捷路径', '#FFD740');
}

function renderQuickNavPage() {
  var paths = getQuickPaths();
  return {
    sections: [
      { type: 'info', title: '快捷导航', desc: '点击下面的路径即可跳转。路径存在状态会实时检查。' },
      {
        type: 'list',
        title: '常用路径',
        empty: '暂无可用路径',
        items: paths.map(function(item) {
          var exists = ExtAPI.file_exists(item.path);
          return {
            label: item.label,
            sub: item.path + (exists ? '' : '  · 路径不存在'),
            icon: exists ? '📁' : '⚠️',
            fn: 'jumpToPath',
            args: [item.path, item.label]
          };
        })
      },
      {
        type: 'actions',
        buttons: [
          { label: '刷新状态', fn: 'refreshQuickNav', style: 'secondary' }
        ]
      }
    ]
  };
}

function jumpToPath(path, label, inputState) {
  if (!ExtAPI.file_exists(path)) {
    return { status: '路径不存在: ' + path, toast: '路径不存在' };
  }
  ExtAPI.navigate(path);
  return { toast: '跳转到: ' + label, status: path };
}

function refreshQuickNav(inputState) {
  return { refresh: true, toast: '已刷新快捷路径' };
}

function registerPath(label, path) {
  var p = path;
  ExtAPI.register_context_menu(
    '⚡ ' + label,
    function(currentPath) {
      ExtAPI.navigate(p);
      ExtAPI.show_toast('跳转到: ' + label, 1.5);
    },
    function(currentPath, isDir) {
      return ExtAPI.file_exists(p);
    }
  );
}

function on_context_menu(path, isDir) {
  ExtAPI.log(EXT_ID, '右键菜单: ' + path, '#FFD740');
}
