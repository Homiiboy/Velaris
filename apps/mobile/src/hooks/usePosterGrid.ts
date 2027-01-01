import { useWindowDimensions } from 'react-native';
import { useWindowInsets } from '@/components/SafeFrame';

/** One responsive poster grid for every list. Use `columns` as the FlatList key too. */
export function usePosterGrid(padding=12,gap=9){
 const {width}=useWindowDimensions();
 const insets=useWindowInsets();
 const available=width-insets.left-insets.right;
 const columns=available<350?2:available<600?3:available<1000?5:7;
 return {columns,gap,cardWidth:Math.floor((available-padding*2-(columns-1)*gap)/columns)};
}
