import { h } from 'vue'
import { ElMessageBox } from 'element-plus'

// Keep user-provided subjects, addresses and filenames as plain text.
export function confirmOperation(title:string, action:string, lines:string[]) {
  return ElMessageBox.confirm(h('div', {
    style:{maxHeight:'50dvh', overflowY:'auto', overflowWrap:'anywhere', lineHeight:'1.7'},
    tabindex:0,
  }, lines.map(line => h('div', line))), title, {
    confirmButtonText:action, cancelButtonText:'返回修改', closeOnClickModal:false,
  }).then(() => true, () => false)
}
