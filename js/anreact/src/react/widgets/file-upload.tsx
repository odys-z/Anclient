
import React from 'react';
import type { Theme } from '@mui/material/styles';
import { withStyles, withWidth } from '../mui-compat';
import PropTypes from "prop-types";
import Box from '@mui/material/Box';

import { invalidStyles } from '../anreact';
import { gCamera, gCameraViewBox } from './my-icon';
import { mimeOf } from '../../utils/file-utils';
import { type Comprops, DetailFormW } from '../crud';

const styles = (theme: Theme) => (Object.assign(
	invalidStyles, {
	imgUploadBox: {
		height: theme.spacing(6),
		border: "solid 1px #aaa2" }
	}
) );

class FileUploadComp extends DetailFormW<Comprops>  {
	state = {
		src: undefined,
	}

	fileInput: HTMLInputElement | undefined = undefined;
	imgPreview: HTMLImageElement | undefined = undefined;
	field: any;
	static propTypes: { tier: PropTypes.Validator<object>; };

	constructor(props: Comprops) {
		super(props);

		this.toShowImage = this.toShowImage.bind(this);

		// usually element in record form must know this
		this.field = props.field;
	}

	componentDidMount() {
		if (this.props.file) {
		}
	}

	toShowImage(_e: any) {
		let that = this;
		let file = this.fileInput?.files?.[0];
		if (!file) return;

		let imageType = /image.*/;

		if (file.type.match(imageType)) {
			var reader = new FileReader();

			reader.onload = function(e) {
				if (that.imgPreview)
					that.imgPreview.src = reader.result as string;
				if (that.props.tier && that.props.tier.rec && that.field.field) {
					that.props.tier.rec[that.field.field] = reader.result;
					that.props.tier.rec.fileMeta = {
						mime: mimeOf( reader.result as string ),
						name: file.name};
				}
			}

			reader.readAsDataURL(file);
		} else {
			this.setState({invalid: true});
		}
	}

	render() {
		let dataimg = this.props.src64 ? this.props.src64 :
				// blank avatar
				`data:image/svg+xml;utf8,<svg xmlns='http://www.w3.org/2000/svg'
				viewBox='${gCameraViewBox}' width='64px' height='64px' fill='rgb(62 80 180)'>${gCamera}</svg>`

		let bg = {
			backgroundImage: `url(\"${dataimg}\")`,
			width: "100%",
			height: "100%",
			position: "relative",
			top: -52,
			opacity: 0
		} as React.CSSProperties;

		let { classes } = this.props;

		return (
		  //<Box style={{height: 48, border: "solid 1px #aaa2"}}>
		  <Box className={ this.props.classBox || classes?.imgUploadBox }>
			<img src={dataimg} style={{ width: "auto", height: "100%" }}
				ref={(ref) => { this.imgPreview = ref as HTMLImageElement; }} />
			<input type='file' style={ bg }
		 		ref={(ref) => { this.fileInput = ref as HTMLInputElement; }}
		 		onChange={ this.toShowImage } />
		  </Box>);
	}
}

FileUploadComp.propTypes = {
	tier: PropTypes.object.isRequired,
};

const FileUpload = withWidth()(withStyles(styles)(FileUploadComp));
export { FileUpload, FileUploadComp };
