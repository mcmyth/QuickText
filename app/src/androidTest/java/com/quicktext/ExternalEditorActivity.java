package com.quicktext;
import android.app.Activity;
import android.os.Bundle;
import android.widget.EditText;
import android.view.inputmethod.InputMethodManager;
/** 独立测试 APK 的输入框，无 Kotlin 运行库依赖。 */
public class ExternalEditorActivity extends Activity {
 @Override public void onCreate(Bundle state) {
  super.onCreate(state);
  EditText input=new EditText(this); input.setText("甲乙"); input.setSelection(1);
  setContentView(input); input.requestFocus();
  input.postDelayed(()->((InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).showSoftInput(input,InputMethodManager.SHOW_IMPLICIT),300);
 }
}
